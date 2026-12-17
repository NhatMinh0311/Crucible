package session_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/prometheus/client_golang/prometheus/testutil"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func outboxCount(t *testing.T, h *harness, typ string, id uuid.UUID) int {
	t.Helper()
	var n int
	_ = h.store.Pool.QueryRow(context.Background(), `SELECT count(*) FROM crucible_outbox WHERE type = $1
		AND payload->'data'->>'sessionId' = $2`, typ, id.String()).Scan(&n)
	return n
}

func TestLabLost(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("AC-R4.1 BR-M1.11 mất máy phiên: READY thành LOST, đang dựng FAILED, đang chờ giữ nguyên; kết nối lại thì NODE_LOST", func(t *testing.T) {
		h := newManualHarness(t, pg, 2*small)
		ready := h.mustCreate(req{})
		h.svc.RunQueue(ctx)
		sess := h.wait(ready, store.PhaseReady)
		h.drv.SetProvisionDelay(time.Hour)
		dựng := h.mustCreate(req{})
		h.svc.RunQueue(ctx)
		h.wait(dựng, store.PhaseProvisioning)
		chờ := h.mustCreate(req{})
		h.svc.RunQueue(ctx)

		h.clock.advance(2 * time.Minute)
		h.svc.RefreshMemory(ctx) // lần đọc thành công cuối: READY + 2 phút (dưới thời gian chờ cấp)
		h.drv.SetMemory(0, errors.New("mất kết nối"))
		h.clock.advance(40 * time.Second)
		h.svc.RefreshMemory(ctx)
		if h.svc.LabLost() || h.phase(ready) != store.PhaseReady {
			t.Fatal("chưa quá LAB_LOST_AFTER mà đã coi là mất kết nối")
		}
		h.clock.advance(10 * time.Second)
		h.svc.RefreshMemory(ctx)
		if !h.svc.LabLost() {
			t.Fatal("quá 45 giây không phản hồi mà chưa coi là mất kết nối")
		}
		if h.phase(ready) != store.PhaseLost || outboxCount(t, h, "runtime.session.lost", ready) != 1 {
			t.Errorf("phiên chạy: pha %s, sự kiện lost %d", h.phase(ready), outboxCount(t, h, "runtime.session.lost", ready))
		}
		// Giờ máy tính tới lúc phát hiện mất kết nối (2 phút 50 giây, làm tròn lên 3) và ghi sổ một lần.
		lostSess := must(store.GetSession(ctx, h.store.Pool, ready))
		var ledger int
		_ = h.store.Pool.QueryRow(ctx, `SELECT minutes FROM usage_ledger WHERE session_id = $1`, ready).Scan(&ledger)
		if lostSess.UsedMinutes == nil || *lostSess.UsedMinutes != 3 || ledger != 3 ||
			lostSess.EndedAt == nil || lostSess.EndedAt.Sub(sess.ReadyAt.Add(2*time.Minute+50*time.Second)).Abs() > 5*time.Second {
			t.Errorf("giờ máy của phiên LOST: used %v, sổ %d, kết thúc %v, sẵn sàng %v", lostSess.UsedMinutes != nil && *lostSess.UsedMinutes == 3, ledger, lostSess.EndedAt, sess.ReadyAt)
		}
		if f := h.wait(dựng, store.PhaseFailed); f.EndReason == nil || *f.EndReason != "PROVISION_FAILED" {
			t.Errorf("phiên đang dựng: %+v", f.EndReason)
		}
		if h.phase(chờ) != store.PhasePending {
			t.Errorf("phiên chờ ở pha %s", h.phase(chờ))
		}
		// FR-004: tạo phiên trong lúc mất kết nối được nhận vào hàng đợi; không cấp phiên nào.
		mới := h.mustCreate(req{})
		h.svc.RunQueue(ctx)
		if h.phase(mới) != store.PhasePending || h.phase(chờ) != store.PhasePending {
			t.Errorf("cấp phiên khi mất kết nối: %s %s", h.phase(mới), h.phase(chờ))
		}

		h.drv.SetProvisionDelay(0)
		// Kết nối lại nhưng xóa môi trường lỗi: phiên vẫn LOST, hàng đợi vẫn mở lại; lần đọc sau xóa được thì dọn xong.
		h.drv.SetDestroyErr(errors.New("xóa lỗi"))
		h.drv.SetMemory(2*small, nil)
		h.svc.RefreshMemory(ctx)
		h.svc.Wait()
		if h.phase(ready) != store.PhaseLost || h.svc.LabLost() {
			t.Errorf("xóa lỗi: pha %s, còn coi mất kết nối %v", h.phase(ready), h.svc.LabLost())
		}
		h.drv.SetDestroyErr(nil)
		h.svc.RefreshMemory(ctx)
		h.svc.Wait()
		got := h.wait(ready, store.PhaseTerminated)
		if got.EndReason == nil || *got.EndReason != "NODE_LOST" || outboxCount(t, h, "runtime.session.terminated", ready) != 1 {
			t.Errorf("sau khi kết nối lại: lý do %v", got.EndReason)
		}
		if h.svc.LabLost() {
			t.Error("kết nối lại mà vẫn coi là mất kết nối")
		}
		for _, in := range must(h.drv.List(ctx)) {
			if in.Handle == *sess.ContainerID {
				t.Error("môi trường của phiên LOST chưa bị xóa")
			}
		}
		h.svc.RunQueue(ctx)
		h.wait(chờ, store.PhaseReady)
	})

	t.Run("AC-R4.2 BR-M1.12 đối soát: xóa mồ côi, giữ tài nguyên của phiên đang dựng, container bị xóa ngoài thì ADMIN", func(t *testing.T) {
		h := newManualHarness(t, pg, 4*small)
		chạy := h.mustCreate(req{})
		mất := h.mustCreate(req{})
		h.svc.RunQueue(ctx)
		h.wait(chạy, store.PhaseReady)
		lost := h.wait(mất, store.PhaseReady)
		h.drv.SetProvisionDelay(time.Hour)
		dựng := h.mustCreate(req{})
		h.svc.RunQueue(ctx)
		h.wait(dựng, store.PhaseProvisioning)
		// Tài nguyên của phiên đang dựng (như mạng, bộ chuyển tiếp của phiên mirror) và một môi trường mồ côi.
		cuaDung, mồCôi := "network:phien-dang-dung", "fake-mo-coi"
		h.drv.Inject(dựng, cuaDung)
		h.drv.Inject(uuid.New(), mồCôi)
		_ = h.drv.Destroy(ctx, *lost.ContainerID) // xóa ngoài runtime-api

		h.clock.advance(time.Second)
		h.svc.ReconcileOrphans(ctx)
		handles := map[string]bool{}
		for _, in := range must(h.drv.List(ctx)) {
			handles[in.Handle] = true
		}
		if handles[mồCôi] || !handles[cuaDung] {
			t.Errorf("mồ côi còn: %v, tài nguyên phiên đang dựng còn: %v", handles[mồCôi], handles[cuaDung])
		}
		if got := testutil.ToFloat64(metrics.OrphanResources.WithLabelValues("container")); got != 1 {
			t.Errorf("crucible_orphan_resources{container} = %v", got)
		}
		if x := h.wait(mất, store.PhaseTerminated); x.EndReason == nil || *x.EndReason != "ADMIN" {
			t.Errorf("container bị xóa ngoài: lý do %v", x.EndReason)
		}
		if h.phase(chạy) != store.PhaseReady || h.phase(dựng) != store.PhaseProvisioning {
			t.Errorf("phiên hợp lệ bị ảnh hưởng: %s %s", h.phase(chạy), h.phase(dựng))
		}
	})
}

func must[T any](v T, err error) T {
	if err != nil {
		panic(err)
	}
	return v
}
