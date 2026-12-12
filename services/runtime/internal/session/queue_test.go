package session_test

import (
	"context"
	"errors"
	"log/slog"
	"testing"
	"time"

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
