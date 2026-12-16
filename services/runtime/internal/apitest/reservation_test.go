package apitest

import (
	"context"
	"net/http"
	"slices"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// nextMonth trả 09:00 giờ Việt Nam ngày 11 của tháng sau, để mọi khung giờ trong kiểm thử cùng một tháng và ở tương lai.
func nextMonth(now time.Time) time.Time {
	return capacity.MonthStart(now).AddDate(0, 1, 10).Add(9 * time.Hour)
}

func reservationBody(ref, quotaRef string, slots int, start time.Time, dur time.Duration) map[string]any {
	return map[string]any{"reservationRef": ref, "quotaAccountRef": quotaRef, "profile": "small", "slots": slots,
		"startsAt": start.Format(time.RFC3339), "endsAt": start.Add(dur).Format(time.RFC3339), "warmImages": []string{"img/lab:1"}}
}

func (h *harness) reserve(body map[string]any) (int, map[string]any) {
	h.t.Helper()
	return h.do(learning, http.MethodPost, "/v1/reservations", body, "Idempotency-Key", newKey())
}

func (h *harness) mustReserve(body map[string]any) string {
	h.t.Helper()
	code, b := h.reserve(body)
	if code != http.StatusCreated {
		h.t.Fatalf("đặt trước: %d %v", code, b)
	}
	return b["id"].(string)
}

func (h *harness) slotHoursUsed(root string) float64 {
	h.t.Helper()
	_, b := h.do(admin, http.MethodGet, "/v1/quota-accounts/"+root, nil)
	return num(b, "usedReservationSlotHoursThisMonth")
}

func (h *harness) phaseOf(id string) string {
	h.t.Helper()
	s, err := store.GetSession(context.Background(), h.store.Pool, uuid.MustParse(id))
	if err != nil {
		h.t.Fatal(err)
	}
	return s.Phase
}

func (h *harness) waitPhase(id, phase string) {
	h.t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for h.phaseOf(id) != phase {
		if time.Now().After(deadline) {
			h.t.Fatalf("phiên %s ở %s, mong đợi %s", id, h.phaseOf(id), phase)
		}
		h.svc.Kick()
		time.Sleep(20 * time.Millisecond)
	}
}

// settle chạy vòng xếp hàng và chờ phiên được cấp dựng xong.
func (h *harness) settle() {
	h.t.Helper()
	h.svc.RunQueue(context.Background())
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		var n int
		_ = h.store.Pool.QueryRow(context.Background(), `SELECT count(*) FROM sessions WHERE phase = 'PROVISIONING'`).Scan(&n)
		if n == 0 {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
	h.t.Fatal("còn phiên PROVISIONING")
}

// moveTo dời đồng hồ của dịch vụ tới t.
func (h *harness) moveTo(t time.Time) { h.clock.advance(t.Sub(h.clock.now())) }

func exam(ref string) map[string]any {
	return map[string]any{"priority": "EXAM", "reservationRef": ref}
}

func TestReservations(t *testing.T) {
	pg := testenv.Postgres(t)

	t.Run("AC-L2.1 BR-M1.7 không đủ sức chứa thì 409 kèm số chỗ cần và số chỗ còn", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		start := nextMonth(h.clock.now())
		code, b := h.reserve(reservationBody("exam:1", "class:a", 9, start, time.Hour))
		c, _ := b["capacity"].(map[string]any)
		if code != http.StatusConflict || b["code"] != "CAPACITY_UNAVAILABLE" || num(c, "requiredSlots") != 9 ||
			num(c, "availableSlots") != 8 || c["profile"] != "small" {
			t.Fatalf("%d %v", code, b)
		}
		id := h.mustReserve(reservationBody("exam:1", "class:a", 8, start, 70*time.Minute))
		_, r := h.do(learning, http.MethodGet, "/v1/reservations/"+id, nil)
		if num(r, "slots") != 8 || num(r, "slotHours") != 12 || num(r, "slotsInUse") != 0 || r["reservationRef"] != "exam:1" {
			t.Fatalf("đặt trước: %v", r)
		}
		code, b = h.reserve(reservationBody("exam:2", "class:a", 1, start.Add(30*time.Minute), time.Hour))
		if code != http.StatusConflict || num(b["capacity"].(map[string]any), "availableSlots") != 0 {
			t.Fatalf("chồng lấn: %d %v", code, b)
		}
		if code, _ := h.reserve(reservationBody("exam:3", "class:a", 8, start.Add(3*time.Hour), time.Hour)); code != http.StatusCreated {
			t.Fatalf("khung không chồng lấn: %d", code)
		}
	})

	t.Run("SC-003 hai mươi đặt trước đồng thời không cùng vượt giới hạn", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		start := nextMonth(h.clock.now())
		var wg sync.WaitGroup
		codes := make([]int, 20)
		for i := range codes {
			wg.Go(func() {
				codes[i], _ = h.reserve(reservationBody("exam:"+uuid.NewString(), "class:sc3", 1, start, time.Hour))
			})
		}
		wg.Wait()
		ok := 0
		for _, c := range codes {
			if c == http.StatusCreated {
				ok++
			}
		}
		if ok != 8 {
			t.Fatalf("%d đặt trước thành công, mong đợi 8: %v", ok, codes)
		}
	})

	t.Run("AC-R2.7 BR-M1.20 vượt ngân sách chỗ × giờ của tháng, hủy trước giờ hoàn lại", func(t *testing.T) {
		h := newHarness(t, pg, 1000*slot)
		h.do(learning, http.MethodPut, "/v1/quota-accounts/class:g1", map[string]any{"parentRef": "instructor:g", "weeklyMinutes": 10, "maxConcurrentSessions": 5})
		start := nextMonth(h.clock.now())
		h.moveTo(start.Add(-24 * time.Hour))
		h.mustReserve(reservationBody("exam:g1", "class:g1", 140, start, 2*time.Hour))
		code, b := h.reserve(reservationBody("exam:g2", "class:g1", 30, start.Add(3*time.Hour), time.Hour))
		if code != http.StatusPaymentRequired || b["code"] != "RESERVATION_BUDGET_EXHAUSTED" {
			t.Fatalf("%d %v", code, b)
		}
		id := h.mustReserve(reservationBody("exam:g3", "class:g1", 20, start.Add(3*time.Hour), time.Hour))
		if got := h.slotHoursUsed("instructor:g"); got != 300 {
			t.Fatalf("đã dùng %v", got)
		}
		if code, _ := h.do(learning, http.MethodDelete, "/v1/reservations/"+id, nil); code != http.StatusNoContent {
			t.Fatal(code)
		}
		if code, _ := h.do(learning, http.MethodDelete, "/v1/reservations/"+id, nil); code != http.StatusNoContent {
			t.Fatalf("hủy lại: %d", code)
		}
		if got := h.slotHoursUsed("instructor:g"); got != 280 {
			t.Fatalf("sau khi hủy còn %v, mong đợi 280", got)
		}
		if code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"slots": 2}); code != http.StatusConflict || b["code"] != "RESERVATION_CLOSED" {
			t.Fatalf("đổi đặt trước đã hủy: %d %v", code, b)
		}
		if code, _ := h.reserve(reservationBody("exam:g3", "class:g1", 1, start.Add(5*time.Hour), time.Hour)); code != http.StatusCreated {
			t.Fatalf("tạo lại cùng reservationRef sau khi hủy: %d", code)
		}
	})

	t.Run("AC-L2.13 BR-M1.28 đổi số chỗ", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		now := h.clock.now()
		id := h.mustReserve(reservationBody("exam:h", "class:h", 4, now.Add(10*time.Minute), time.Hour))
		var sessions []string
		for range 3 {
			s := createSession(h, "class:h", exam("exam:h"))
			sessions = append(sessions, s["id"].(string))
		}
		h.settle()
		for _, s := range sessions {
			h.waitPhase(s, "READY")
		}
		_, r := h.do(learning, http.MethodGet, "/v1/reservations/"+id, nil)
		if num(r, "slotsInUse") != 3 {
			t.Fatalf("slotsInUse: %v", r)
		}
		if code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"slots": 2}); code != http.StatusConflict || b["code"] != "RESERVATION_SLOTS_IN_USE" {
			t.Fatalf("giảm dưới số chỗ đang dùng: %d %v", code, b)
		}
		if code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"slots": 9}); code != http.StatusConflict || b["code"] != "CAPACITY_UNAVAILABLE" {
			t.Fatalf("tăng vượt sức chứa: %d %v", code, b)
		}
		code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"slots": 8})
		if code != http.StatusOK || num(b, "slots") != 8 {
			t.Fatalf("tăng trong giới hạn: %d %v", code, b)
		}

		future := nextMonth(now)
		fid := h.mustReserve(reservationBody("exam:h2", "class:h", 8, future, time.Hour))
		code, b = h.do(learning, http.MethodPatch, "/v1/reservations/"+fid, map[string]any{"slots": 5})
		if code != http.StatusOK || num(b, "slotHours") != 5 {
			t.Fatalf("giảm trước giờ bắt đầu hoàn lại phần giảm: %d %v", code, b)
		}
	})

	t.Run("BR-M1.28 tăng vượt ngân sách bị từ chối và giữ nguyên", func(t *testing.T) {
		h := newHarness(t, pg, 1000*slot)
		h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:k", map[string]any{"weeklyMinutes": 10, "maxConcurrentSessions": 5, "monthlyReservationSlotHours": 10})
		id := h.mustReserve(reservationBody("exam:k", "instructor:k", 10, nextMonth(h.clock.now()), time.Hour))
		code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"slots": 11})
		if code != http.StatusPaymentRequired || b["code"] != "RESERVATION_BUDGET_EXHAUSTED" {
			t.Fatalf("%d %v", code, b)
		}
		if _, r := h.do(learning, http.MethodGet, "/v1/reservations/"+id, nil); num(r, "slots") != 10 {
			t.Fatalf("số chỗ phải giữ nguyên: %v", r)
		}
	})

	t.Run("BR-M1.32 đổi khung giờ", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		now := h.clock.now()
		started := h.mustReserve(reservationBody("exam:m1", "class:m", 1, now.Add(10*time.Minute), time.Hour))
		code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+started, map[string]any{"startsAt": now.Add(time.Hour).Format(time.RFC3339),
			"endsAt": now.Add(2 * time.Hour).Format(time.RFC3339)})
		if code != http.StatusConflict || b["code"] != "RESERVATION_STARTED" {
			t.Fatalf("đổi khi đã giữ chỗ: %d %v", code, b)
		}
		start := nextMonth(now)
		h.moveTo(start.Add(-24 * time.Hour))
		id := h.mustReserve(reservationBody("exam:m2", "class:m", 7, start, time.Hour))
		code, b = h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"startsAt": start.Add(30 * time.Minute).Format(time.RFC3339),
			"endsAt": start.Add(90 * time.Minute).Format(time.RFC3339)})
		if code != http.StatusOK || b["startsAt"] == nil {
			t.Fatalf("dời chồng lấn chính nó: %d %v", code, b)
		}
		h.mustReserve(reservationBody("exam:m3", "class:m", 2, start.Add(4*time.Hour), time.Hour))
		code, b = h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"startsAt": start.Add(4 * time.Hour).Format(time.RFC3339),
			"endsAt": start.Add(5 * time.Hour).Format(time.RFC3339)})
		if code != http.StatusConflict || b["code"] != "CAPACITY_UNAVAILABLE" {
			t.Fatalf("khung mới vượt sức chứa: %d %v", code, b)
		}
		if _, r := h.do(learning, http.MethodGet, "/v1/reservations/"+id, nil); r["startsAt"] != start.Add(30*time.Minute).UTC().Format(time.RFC3339) {
			t.Fatalf("khung cũ phải giữ nguyên: %v", r["startsAt"])
		}
		usedThis := h.slotHoursUsed("class:m")
		later := start.AddDate(0, 1, 0)
		if code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{"startsAt": later.Format(time.RFC3339),
			"endsAt": later.Add(time.Hour).Format(time.RFC3339)}); code != http.StatusOK {
			t.Fatalf("dời sang tháng khác: %d %v", code, b)
		}
		if got := h.slotHoursUsed("class:m"); got != usedThis-7 {
			t.Errorf("chỗ × giờ chuyển khỏi tháng cũ: %v → %v", usedThis, got)
		}
	})

	t.Run("getCapacity và findCapacityWindows", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		start := nextMonth(h.clock.now())
		h.mustReserve(reservationBody("exam:w", "class:w", 8, start, 3*time.Hour))
		q := "?profile=small&from=" + start.UTC().Format(time.RFC3339) + "&to=" + start.Add(time.Hour).UTC().Format(time.RFC3339)
		code, c := h.do(learning, http.MethodGet, "/v1/capacity"+q, nil)
		if code != http.StatusOK || num(c, "totalSlots") != 10 || num(c, "reservedSlots") != 8 || num(c, "availableSlots") != 2 {
			t.Fatalf("%d %v", code, c)
		}
		wq := "?profile=small&slots=5&durationMinutes=60&limit=2&from=" + start.UTC().Format(time.RFC3339)
		code, w := h.do(learning, http.MethodGet, "/v1/capacity/windows"+wq, nil)
		ws, _ := w["windows"].([]any)
		if code != http.StatusOK || len(ws) != 2 {
			t.Fatalf("%d %v", code, w)
		}
		first := ws[0].(map[string]any)
		if want := start.Add(3*time.Hour + 30*time.Minute).UTC().Format(time.RFC3339); first["startsAt"] != want {
			t.Fatalf("khung đầu %v, mong đợi %s", first["startsAt"], want)
		}
		if code, _ := h.do(student, http.MethodGet, "/v1/capacity"+q, nil); code != http.StatusForbidden {
			t.Errorf("người dùng thường đọc sức chứa: %d", code)
		}
	})

	t.Run("US5 kiểm tra image, capability, thời gian và lặp lại an toàn", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		start := nextMonth(h.clock.now())
		bad := reservationBody("exam:v", "class:v", 1, start, time.Hour)
		bad["warmImages"] = []string{"nginx:latest"}
		if code, b := h.reserve(bad); code != http.StatusUnprocessableEntity || b["code"] != "ENVIRONMENT_NOT_ALLOWED" {
			t.Errorf("image ngoài danh sách: %d %v", code, b)
		}
		bad = reservationBody("exam:v", "class:v", 1, start, time.Hour)
		bad["warmCapabilities"] = []string{"NET_ADMIN"}
		h.reservations.AllowedCapabilities = nil // bản cài đặt không cấp NET_ADMIN (runc)
		if code, b := h.reserve(bad); code != http.StatusUnprocessableEntity || b["code"] != "ENVIRONMENT_NOT_ALLOWED" {
			t.Errorf("capability ngoài danh sách: %d %v", code, b)
		}
		h.reservations.AllowedCapabilities = []string{"NET_ADMIN"}
		if code, _ := h.reserve(reservationBody("exam:v", "class:v", 1, h.clock.now().Add(-time.Hour), 2*time.Hour)); code != http.StatusBadRequest {
			t.Errorf("giờ bắt đầu đã qua: %d", code)
		}
		key := newKey()
		body := reservationBody("exam:v", "class:v", 1, start, time.Hour)
		body["warmImages"] = []string{"img/lab:1", "img/lab:2"}
		_, first := h.do(learning, http.MethodPost, "/v1/reservations", body, "Idempotency-Key", key)
		code, again := h.do(learning, http.MethodPost, "/v1/reservations", body, "Idempotency-Key", key)
		if code != http.StatusCreated || again["id"] != first["id"] {
			t.Errorf("gửi lại cùng khóa: %d %v %v", code, first, again)
		}
		if code, b := h.reserve(body); code != http.StatusBadRequest {
			t.Errorf("reservationRef trùng: %d %v", code, b)
		}
		// CR-DOC-03 mục 3.3: gửi lại cùng khóa sau khi giờ bắt đầu đã qua vẫn nhận phản hồi đã lưu, không bị kiểm tra lại.
		past := start.Sub(h.clock.now()) + time.Minute
		h.clock.advance(past)
		code, late := h.do(learning, http.MethodPost, "/v1/reservations", body, "Idempotency-Key", key)
		h.clock.advance(-past)
		if code != http.StatusCreated || late["id"] != first["id"] {
			t.Errorf("gửi lại cùng khóa sau giờ bắt đầu: %d %v", code, late)
		}
		deadline := time.Now().Add(5 * time.Second)
		for !slices.Contains(h.drv.Pulled(), "img/lab:2") {
			if time.Now().After(deadline) {
				t.Fatalf("ADR-0007 image chưa được kéo sẵn: %v", h.drv.Pulled())
			}
			time.Sleep(20 * time.Millisecond)
		}
	})
}

// Vòng xếp hàng dùng đặt trước (spec 006 US3.2–US3.4, T020).
func TestQueueWithReservations(t *testing.T) {
	pg := testenv.Postgres(t)

	t.Run("BR-M1.6 AC-R2.2 chỗ đặt trước chỉ cấp cho phiên thi của kỳ thi đó", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		h.mustReserve(reservationBody("exam:q", "class:q", 8, h.clock.now().Add(10*time.Minute), time.Hour))
		p1, p2 := createSession(h, "class:q")["id"].(string), createSession(h, "class:q")["id"].(string)
		h.settle()
		h.waitPhase(p1, "READY")
		h.waitPhase(p2, "READY")
		p3 := createSession(h, "class:q")["id"].(string)
		other := createSession(h, "class:q", exam("exam:khac"))["id"].(string)
		mine := createSession(h, "class:q", exam("exam:q"))["id"].(string)
		h.settle()
		h.waitPhase(mine, "READY")
		if h.phaseOf(p3) != "PENDING" || h.phaseOf(other) != "PENDING" {
			t.Fatalf("phiên ngoài kỳ thi phải chờ: %s %s", h.phaseOf(p3), h.phaseOf(other))
		}
	})

	t.Run("AC-L2.13 hết chỗ đặt trước thì dùng sức chứa chung với ưu tiên EXAM", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		h.mustReserve(reservationBody("exam:r", "class:r", 1, h.clock.now().Add(10*time.Minute), time.Hour))
		first := createSession(h, "class:r", exam("exam:r"))["id"].(string)
		h.settle()
		h.waitPhase(first, "READY")
		second := createSession(h, "class:r", exam("exam:r"))["id"].(string)
		h.settle()
		h.waitPhase(second, "READY")
		s, _ := store.GetSession(context.Background(), h.store.Pool, uuid.MustParse(second))
		if s.ReservedSlot {
			t.Fatal("phiên thứ hai phải dùng sức chứa chung")
		}
	})

	t.Run("spec 006 mục 8 phiên luyện tập không được cấp nếu chồng lên khung giữ chỗ sắp tới", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		h.mustReserve(reservationBody("exam:s", "class:s", 8, h.clock.now().Add(45*time.Minute), time.Hour))
		a, b := createSession(h, "class:s")["id"].(string), createSession(h, "class:s")["id"].(string)
		h.settle()
		h.waitPhase(a, "READY")
		h.waitPhase(b, "READY")
		c := createSession(h, "class:s")["id"].(string)
		h.settle()
		if h.phaseOf(c) != "PENDING" {
			t.Fatalf("phiên 60 phút chồng khung giữ chỗ từ phút 30: %s", h.phaseOf(c))
		}
	})
}
