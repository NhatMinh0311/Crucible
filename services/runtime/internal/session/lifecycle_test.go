package session_test

import (
	"context"
	"strconv"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// hookNotifier gọi hook khi Tick phát khung cho một phiên, mô phỏng yêu cầu HTTP chen vào giữa lượt Tick.
type hookNotifier struct {
	mu   sync.Mutex
	hook func(id uuid.UUID, frame any)
}

func (n *hookNotifier) Notify(id uuid.UUID, frame any) {
	n.mu.Lock()
	h := n.hook
	n.mu.Unlock()
	if h != nil {
		h(id, frame)
	}
}
func (n *hookNotifier) CloseSession(uuid.UUID, string) {}

// Kiểm thử hồi quy của lượt review toàn bộ M1 (16/12/2026) cho vòng đời phiên.
func TestLifecycleRegressions(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("SES-S1 gia hạn chen giữa lượt Tick thì phiên không bị đánh dấu EXPIRING", func(t *testing.T) {
		h := newManualHarness(t, pg, 10*small)
		a := h.mustCreate(req{ttl: 30})
		b := h.mustCreate(req{ttl: 30})
		h.settle()
		h.wait(a, store.PhaseReady)
		h.wait(b, store.PhaseReady)
		h.clock.advance(26 * time.Minute) // cả hai còn 4 phút, trong ngưỡng cảnh báo 5 phút
		n := &hookNotifier{}
		n.hook = func(id uuid.UUID, _ any) {
			if id == a {
				n.mu.Lock()
				n.hook = nil
				n.mu.Unlock()
				if _, err := h.svc.Extend(ctx, b, 30); err != nil {
					t.Errorf("gia hạn: %v", err)
				}
			}
		}
		h.svc.SetNotifier(n)
		h.svc.Tick(ctx)
		s, _ := store.GetSession(ctx, h.store.Pool, b)
		if s.Phase != store.PhaseReady || s.ExpiringNotified {
			t.Fatalf("phiên vừa gia hạn còn 34 phút bị đánh dấu %s, expiringNotified=%v", s.Phase, s.ExpiringNotified)
		}
	})

	t.Run("SES-S1 hoạt động chen giữa lượt Tick thì phiên không bị kết thúc IDLE", func(t *testing.T) {
		h := newManualHarness(t, pg, 10*small)
		a := h.mustCreate(req{ttl: 35})
		b := h.mustCreate(req{ttl: 120})
		h.svc.RunQueue(ctx)
		h.wait(a, store.PhaseReady)
		h.wait(b, store.PhaseReady)
		h.clock.advance(31 * time.Minute) // a còn 4 phút (cảnh báo), b không hoạt động quá 30 phút
		n := &hookNotifier{}
		n.hook = func(id uuid.UUID, _ any) {
			if id == a {
				n.mu.Lock()
				n.hook = nil
				n.mu.Unlock()
				h.svc.Touch(b) // học viên gõ phím trên terminal của b
			}
		}
		h.svc.SetNotifier(n)
		h.svc.Tick(ctx)
		if p := h.phase(b); p != store.PhaseReady {
			t.Fatalf("phiên vừa có hoạt động bị kết thúc: %s", p)
		}
	})

	t.Run("BR-M1.10 không gia hạn phiên đã quá giờ hết hạn", func(t *testing.T) {
		h := newManualHarness(t, pg, 10*small)
		id := h.mustCreate(req{ttl: 10})
		h.svc.RunQueue(ctx)
		h.wait(id, store.PhaseReady)
		h.clock.advance(10*time.Minute + time.Second)
		if _, err := h.svc.Extend(ctx, id, 10); code(err) != "SESSION_NOT_ACTIVE" {
			t.Fatalf("mong đợi SESSION_NOT_ACTIVE, nhận %v", err)
		}
	})

	t.Run("SES-M1 phiên hết hạn ghi đúng số phút, không cộng thừa phút xử lý muộn", func(t *testing.T) {
		h := newManualHarness(t, pg, 10*small)
		id := h.mustCreate(req{ttl: 1})
		h.settle()
		h.wait(id, store.PhaseReady)
		h.clock.advance(time.Minute + 3*time.Second) // Tick chạy muộn vài giây sau giờ hết hạn
		h.svc.Tick(ctx)
		s := h.wait(id, store.PhaseTerminated)
		if s.UsedMinutes != nil && *s.UsedMinutes != 1 {
			t.Fatalf("phiên TTL 1 phút ghi %d phút", *s.UsedMinutes)
		}
	})
}

// failReadyWrites làm lần chuyển sang READY lỗi n lần (n âm: luôn lỗi), mô phỏng CSDL lỗi đúng lúc ghi trạng thái.
func failReadyWrites(t *testing.T, h *harness, n int) {
	t.Helper()
	_, err := h.store.Pool.Exec(context.Background(), `
		CREATE SEQUENCE fail_ready_seq;
		CREATE FUNCTION fail_ready() RETURNS trigger AS $$
		BEGIN
			-- nextval không bị rollback cùng ngoại lệ, nên đếm được số lần đã lỗi.
			IF NEW.phase = 'READY' AND OLD.phase = 'PROVISIONING' AND (`+strconv.Itoa(n)+` < 0 OR nextval('fail_ready_seq') <= `+strconv.Itoa(n)+`) THEN
				RAISE EXCEPTION 'lỗi ghi giả lập';
			END IF;
			RETURN NEW;
		END $$ LANGUAGE plpgsql;
		CREATE TRIGGER fail_ready BEFORE UPDATE ON sessions FOR EACH ROW EXECUTE FUNCTION fail_ready();`)
	if err != nil {
		t.Fatal(err)
	}
}

func TestProvisionWriteFailures(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("SES-S2 ghi READY lỗi một lần thì thử lại thành công", func(t *testing.T) {
		h := newManualHarness(t, pg, 10*small)
		failReadyWrites(t, h, 1)
		id := h.mustCreate(req{})
		h.svc.RunQueue(ctx)
		h.wait(id, store.PhaseReady)
	})

	t.Run("SES-S2 ghi READY lỗi mãi thì phiên FAILED, không kẹt PROVISIONING", func(t *testing.T) {
		h := newManualHarness(t, pg, 10*small)
		failReadyWrites(t, h, -1)
		id := h.mustCreate(req{})
		h.svc.RunQueue(ctx)
		s := h.wait(id, store.PhaseFailed)
		if s.EndReason == nil || *s.EndReason != "PROVISION_FAILED" {
			t.Fatalf("lý do kết thúc: %v", s.EndReason)
		}
		if h.drv.Running() != 0 {
			t.Errorf("còn %d môi trường", h.drv.Running())
		}
	})

	t.Run("SES-S2 phiên PROVISIONING không còn goroutine dựng được Tick chuyển FAILED", func(t *testing.T) {
		h := newManualHarness(t, pg, 10*small)
		id := h.mustCreate(req{})
		if _, err := h.store.Pool.Exec(ctx, `UPDATE sessions SET phase = 'PROVISIONING', admitted_at = $2 WHERE id = $1`,
			id, h.clock.now()); err != nil {
			t.Fatal(err)
		}
		h.svc.Tick(ctx)
		if p := h.phase(id); p != store.PhaseProvisioning {
			t.Fatalf("chưa quá hạn dựng mà đã đổi pha: %s", p)
		}
		h.clock.advance(3 * time.Minute)
		h.svc.Tick(ctx)
		h.wait(id, store.PhaseFailed)
	})
}

var _ session.Notifier = (*hookNotifier)(nil)

// Dừng có kiểm soát không chờ lần dựng môi trường đang chạy tới PROVISION_TIMEOUT (review M1, P2).
func TestWaitCancelsProvisioning(t *testing.T) {
	h := newHarness(t, testenv.Postgres(t), 10<<30)
	h.drv.SetProvisionDelay(time.Hour)
	h.mustCreate(req{})
	h.svc.RunQueue(context.Background())
	time.Sleep(200 * time.Millisecond)
	done := make(chan struct{})
	go func() { h.svc.Wait(); close(done) }()
	select {
	case <-done:
	case <-time.After(5 * time.Second):
		t.Fatal("Wait chờ lần dựng môi trường đang chạy")
	}
}
