package apitest

import (
	"context"
	"encoding/json"
	"net/http"
	"slices"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func (h *harness) handle(typ string, data map[string]any) {
	h.t.Helper()
	raw, _ := json.Marshal(data)
	e := events.Incoming{ID: uuid.New(), Type: typ, Subject: "s", Sequence: 1, Time: h.clock.now(), Data: raw}
	err := h.store.InTx(context.Background(), func(tx pgx.Tx) error {
		return h.reservations.Handlers()[typ](context.Background(), tx, e)
	})
	if err != nil {
		h.t.Fatal(err)
	}
}

func TestEventHandlers(t *testing.T) {
	pg := testenv.Postgres(t)

	t.Run("BR-M1.20 kỳ thi đóng thì thôi giữ chỗ, ngân sách không hoàn lại", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		now := h.clock.now()
		h.mustReserve(reservationBody("exam:dong", "class:z", 8, now.Add(10*time.Minute), 2*time.Hour))
		used := h.slotHoursUsedAt("class:z", now.Add(10*time.Minute))
		if code, _ := h.reserve(reservationBody("exam:sau", "class:z", 5, now.Add(20*time.Minute), time.Hour)); code != http.StatusConflict {
			t.Fatalf("trước khi đóng phải hết chỗ: %d", code)
		}
		h.handle(events.ExamClosed, map[string]any{"examId": "1", "reservationRef": "exam:dong", "closedAt": now})
		if code, b := h.reserve(reservationBody("exam:sau", "class:z", 5, now.Add(20*time.Minute), time.Hour)); code != http.StatusCreated {
			t.Fatalf("sau khi kỳ thi đóng chỗ được giải phóng: %d %v", code, b)
		}
		if got := h.slotHoursUsedAt("class:z", now.Add(10*time.Minute)); got != used+5 {
			t.Errorf("ngân sách không hoàn lại khi kỳ thi đóng: %v → %v", used, got)
		}
	})

	t.Run("R06 ADR-0007 bài lab xuất bản thì kéo sẵn image", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		h.handle(events.LabPublished, map[string]any{"image": "img/moi:2"})
		h.handle(events.LabPublished, map[string]any{"image": "docker.io/la:1"})
		deadline := time.Now().Add(5 * time.Second)
		for !slices.Contains(h.drv.Pulled(), "img/moi:2") {
			if time.Now().After(deadline) {
				t.Fatalf("chưa kéo: %v", h.drv.Pulled())
			}
			time.Sleep(20 * time.Millisecond)
		}
		time.Sleep(100 * time.Millisecond)
		if slices.Contains(h.drv.Pulled(), "docker.io/la:1") {
			t.Error("không kéo image ngoài danh sách cho phép")
		}
	})
}

// slotHoursUsedAt đọc ngân sách đã dùng của tháng chứa t ở tài khoản gốc.
func (h *harness) slotHoursUsedAt(root string, t time.Time) float64 {
	h.t.Helper()
	saved := h.clock.now()
	h.moveTo(t)
	defer h.moveTo(saved)
	return h.slotHoursUsed(root)
}
