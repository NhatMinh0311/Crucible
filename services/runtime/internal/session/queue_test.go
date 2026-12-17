package session_test

import (
	"context"
	"errors"
	"log/slog"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func TestQueue(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("AC-R2.1 R04 hết chỗ thì chờ, báo vị trí trong hàng đợi", func(t *testing.T) {
		h := newHarness(t, pg, 2*small)
		a, b, c := h.mustCreate(req{}), h.mustCreate(req{}), h.mustCreate(req{})
		h.settle()
		h.wait(a, store.PhaseReady)
		h.wait(b, store.PhaseReady)
		v, err := h.svc.View(ctx, c)
		if err != nil || v.Phase != api.PhasePENDING || v.QueuePosition == nil || *v.QueuePosition != 1 {
			t.Fatalf("phiên thứ ba: %+v %v", v, err)
		}
		if v, _ := h.svc.View(ctx, a); v.QueuePosition != nil {
			t.Errorf("phiên đã cấp không có vị trí hàng đợi")
		}
	})

	t.Run("BR-M1.4 BR-M1.5 EXAM được cấp trước, phiên đang chạy không bị dừng", func(t *testing.T) {
		h := newHarness(t, pg, small)
		running := h.mustCreate(req{})
		h.settle()
		h.wait(running, store.PhaseReady)
		practice := h.mustCreate(req{})
		exam := h.mustCreate(req{priority: api.EXAM})
		h.settle()
		if h.phase(running) != store.PhaseReady || h.phase(practice) != store.PhasePending || h.phase(exam) != store.PhasePending {
			t.Fatalf("trước khi có chỗ: %s %s %s", h.phase(running), h.phase(practice), h.phase(exam))
		}
		if v, _ := h.svc.View(ctx, practice); v.QueuePosition == nil || *v.QueuePosition != 2 {
			t.Errorf("phiên luyện tập xếp sau phiên thi: %+v", v.QueuePosition)
		}
		if _, err := h.svc.Terminate(ctx, running, api.EndReasonCOMPLETED); err != nil {
			t.Fatal(err)
		}
		h.wait(exam, store.PhaseReady)
		h.settle()
		if h.phase(practice) != store.PhasePending {
			t.Errorf("phiên luyện tập phải còn chờ: %s", h.phase(practice))
		}
	})

	t.Run("AC-R2.3 BR-M1.8 chờ quá queue.timeoutMinutes thì QUEUE_TIMEOUT", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		id := h.mustCreate(req{})
		h.settle()
		h.clock.advance(9 * time.Minute)
		h.settle()
		if h.phase(id) != store.PhasePending {
			t.Fatalf("chưa quá hạn: %s", h.phase(id))
		}
		h.clock.advance(2 * time.Minute)
		h.settle()
		s := h.wait(id, store.PhaseFailed)
		if s.EndReason == nil || *s.EndReason != string(api.EndReasonQUEUETIMEOUT) {
			t.Fatalf("lý do: %v", s.EndReason)
		}
		var n int
		_ = h.store.Pool.QueryRow(ctx, `SELECT count(*) FROM crucible_outbox WHERE type = $1 AND subject = $2`,
			events.SessionFailed, id.String()).Scan(&n)
		if n != 1 {
			t.Errorf("số sự kiện runtime.session.failed = %d", n)
		}
	})

	t.Run("phiên mirror tính chi phí bộ chuyển tiếp", func(t *testing.T) {
		h := newHarnessWith(t, pg, 2*small, func(o *session.Options) { o.Costs.Mirror = true })
		a := h.mustCreate(req{network: "mirror"})
		b := h.mustCreate(req{network: "mirror"})
		h.settle()
		h.wait(a, store.PhaseReady)
		if h.phase(b) != store.PhasePending {
			t.Fatalf("hai phiên mirror (2 × 416 MiB) không vừa 640 MiB: %s", h.phase(b))
		}
		s, _ := store.GetSession(ctx, h.store.Pool, a)
		if s.CapacityBytes != small+96<<20 || s.AdmittedAt == nil {
			t.Errorf("chi phí chốt lúc cấp: %d", s.CapacityBytes)
		}
	})

	t.Run("chưa đọc được bộ nhớ của máy phiên thì không cấp", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		h.drv.SetMemory(0, errors.New("docker info lỗi"))
		id := h.mustCreate(req{})
		h.settle()
		if h.phase(id) != store.PhasePending {
			t.Fatalf("%s", h.phase(id))
		}
		h.drv.SetMemory(small, nil)
		h.svc.RefreshMemory(ctx)
		h.settle()
		h.wait(id, store.PhaseReady)
	})

	t.Run("phiên chờ bị kết thúc trong lúc vòng xếp hàng chạy không bị cấp lại", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		id := h.mustCreate(req{})
		h.settle()
		// Giữ khóa dòng như transaction của Terminate, cho tới khi kết thúc phiên xong.
		tx, err := h.store.Pool.Begin(ctx)
		if err != nil {
			t.Fatal(err)
		}
		defer func() { _ = tx.Rollback(ctx) }()
		if _, err := tx.Exec(ctx, `SELECT id FROM sessions WHERE id = $1 FOR UPDATE`, id); err != nil {
			t.Fatal(err)
		}
		h.drv.SetMemory(small, nil)
		h.svc.RefreshMemory(ctx)
		done := make(chan struct{})
		go func() { h.svc.RunQueue(ctx); close(done) }()
		time.Sleep(300 * time.Millisecond)
		if _, err := tx.Exec(ctx, `UPDATE sessions SET phase = 'TERMINATED', end_reason = 'CANCELLED', ended_at = now()
			WHERE id = $1`, id); err != nil {
			t.Fatal(err)
		}
		if err := tx.Commit(ctx); err != nil {
			t.Fatal(err)
		}
		<-done
		time.Sleep(300 * time.Millisecond)
		s, err := store.GetSession(ctx, h.store.Pool, id)
		if err != nil {
			t.Fatal(err)
		}
		if s.Phase != store.PhaseTerminated || s.EndReason == nil || s.EndedAt == nil || h.drv.Running() != 0 {
			t.Fatalf("phiên đã kết thúc bị ghi đè: pha %s, endReason %v, môi trường đang chạy %d", s.Phase, s.EndReason, h.drv.Running())
		}
	})

	t.Run("BR-M1.17 container dừng khi runtime-api không chạy: đối soát dùng lý do của BR-M1.17", func(t *testing.T) {
		// Review M1, P2: đối soát từng gán ADMIN cho mọi phiên có container không chạy, kể cả container đã dừng vì
		// hết bộ nhớ; ADMIN chỉ dành cho container không còn (BR-M1.12).
		h := newHarness(t, pg, 10<<30)
		oom, failed, gone := h.mustCreate(req{}), h.mustCreate(req{}), h.mustCreate(req{})
		h.settle()
		for _, id := range []uuid.UUID{oom, failed, gone} {
			h.wait(id, store.PhaseReady)
		}
		handle := func(id uuid.UUID) string {
			s, err := store.GetSession(ctx, h.store.Pool, id)
			if err != nil || s.ContainerID == nil {
				t.Fatal(err)
			}
			return *s.ContainerID
		}
		h.drv.MarkStopped(handle(oom), true)
		h.drv.MarkStopped(handle(failed), false)
		if err := h.drv.Destroy(ctx, handle(gone)); err != nil {
			t.Fatal(err)
		}
		restarted := session.New(h.store, h.drv, slog.Default(), session.Options{EventsSource: "/x"})
		if err := restarted.Reconcile(ctx); err != nil {
			t.Fatal(err)
		}
		for id, want := range map[uuid.UUID]string{oom: "OUT_OF_MEMORY", failed: "ENVIRONMENT_FAILED", gone: "ADMIN"} {
			s, _ := store.GetSession(ctx, h.store.Pool, id)
			if s.Phase != store.PhaseTerminated || s.EndReason == nil || *s.EndReason != want {
				t.Errorf("phiên %s: pha %s, lý do %v, mong đợi %s", id, s.Phase, deref(s.EndReason), want)
			}
		}
	})

	t.Run("khởi động lại giữ phiên đang chờ", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		id := h.mustCreate(req{})
		h.settle()
		restarted := session.New(h.store, h.drv, slog.Default(), session.Options{EventsSource: "/x"})
		if err := restarted.Reconcile(ctx); err != nil {
			t.Fatal(err)
		}
		if h.phase(id) != store.PhasePending {
			t.Fatalf("phiên chờ bị đổi thành %s", h.phase(id))
		}
	})
}

func deref(p *string) string {
	if p == nil {
		return "<nil>"
	}
	return *p
}

// Phiên được cấp trước migration 0002 có capacity_bytes = 0 vẫn chiếm chỗ khi xếp hàng (review M1, P2).
func TestLegacySessionCountsCapacity(t *testing.T) {
	ctx := context.Background()
	h := newHarness(t, testenv.Postgres(t), 400<<20) // một chỗ small: 256 MiB + 64 MiB chi phí sandbox
	first := h.mustCreate(req{})
	h.settle()
	h.wait(first, store.PhaseReady)
	if _, err := h.store.Pool.Exec(ctx, `UPDATE sessions SET capacity_bytes = 0 WHERE id = $1`, first); err != nil {
		t.Fatal(err)
	}
	second := h.mustCreate(req{})
	h.settle()
	if p := h.phase(second); p != store.PhasePending {
		t.Fatalf("phiên thứ hai được cấp khi máy phiên đã hết chỗ: %s", p)
	}
}

// CR-DOC-03 mục 3.3: gửi lại createSession cùng khóa sau khi danh sách image của bản cài đặt đổi vẫn nhận phản hồi đã
// lưu, không bị kiểm tra lại (review PR #73).
func TestCreateReplayAfterConfigChange(t *testing.T) {
	ctx := context.Background()
	h := newHarness(t, testenv.Postgres(t), 10<<30)
	key := uuid.New()
	body := api.SessionCreate{OwnerUserId: uuid.New(), Priority: api.PRACTICE, QuotaAccountRef: "class:test",
		Environment: api.RenderedEnvironment{Image: "img/lab:1", Profile: api.Small, Network: "none", TtlMinutes: 60,
			IdleMinutes: 30, MaxExtensionMinutes: 30}}
	first, err := h.svc.Create(ctx, "test", key, body)
	if err != nil {
		t.Fatal(err)
	}
	changed := session.New(h.store, h.drv, slog.Default(), session.Options{EventsSource: "/x", ImagePrefixes: []string{"khac/"}})
	again, err := changed.Create(ctx, "test", key, body)
	if err != nil || !again.Replayed || again.Session.Id != first.Session.Id {
		t.Fatalf("gửi lại cùng khóa: %+v %v", again, err)
	}
	if _, err := changed.Create(ctx, "test", uuid.New(), body); err == nil {
		t.Fatal("khóa mới với image ngoài danh sách phải bị từ chối")
	}
}
