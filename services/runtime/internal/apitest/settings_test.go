package apitest

import (
	"fmt"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func TestSettings(t *testing.T) {
	pg := testenv.Postgres(t)

	t.Run("AC-P1.1 chỉ ADMIN xem, sửa, xem lịch sử tham số", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		for _, c := range []caller{student, learning} {
			for _, r := range []struct{ method, path string }{{http.MethodGet, "/v1/settings"},
				{http.MethodPut, "/v1/settings/queue.timeoutMinutes"}, {http.MethodGet, "/v1/settings/queue.timeoutMinutes/history"}} {
				var body any
				if r.method == http.MethodPut {
					body = map[string]any{"value": 20}
				}
				if code, b := h.do(c, r.method, r.path, body); code != http.StatusForbidden || b["code"] != "FORBIDDEN" {
					t.Errorf("%s %s %s: %d %v", c.sub, r.method, r.path, code, b)
				}
			}
		}
		code, b := h.do(admin, http.MethodGet, "/v1/settings", nil)
		items, _ := b["items"].([]any)
		if code != http.StatusOK || len(items) != 11 {
			t.Fatalf("listSettings: %d %v", code, b)
		}
		first := items[0].(map[string]any)
		if first["key"] != "queue.timeoutMinutes" || first["value"] != 10.0 || first["defaultValue"] != 10.0 ||
			first["unit"] != "MINUTES" || first["updatedAt"] != nil {
			t.Errorf("tham số chưa sửa: %v", first)
		}
	})

	t.Run("AC-P1.2 ngoài khoảng, không nguyên trả 422; khóa lạ trả 404", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		for _, v := range []any{0, 61, 2.5} {
			if code, b := h.do(admin, http.MethodPut, "/v1/settings/queue.timeoutMinutes", map[string]any{"value": v}); code != http.StatusUnprocessableEntity || b["code"] != "SETTING_OUT_OF_RANGE" {
				t.Errorf("giá trị %v: %d %v", v, code, b)
			}
		}
		if code, b := h.do(admin, http.MethodPut, "/v1/settings/reservation.maxCapacityRatio", map[string]any{"value": 0.95}); code != http.StatusOK || b["value"] != 0.95 {
			t.Errorf("tỉ lệ biên trên phải lưu đúng 0.95: %d %v", code, b)
		}
		for _, path := range []string{"/v1/settings/khong.co", "/v1/settings/khong.co/history"} {
			method, body := http.MethodGet, any(nil)
			if path == "/v1/settings/khong.co" {
				method, body = http.MethodPut, map[string]any{"value": 1}
			}
			if code, b := h.do(admin, method, path, body); code != http.StatusNotFound {
				t.Errorf("%s %s: %d %v", method, path, code, b)
			}
		}
	})

	t.Run("AC-P1.3 lịch sử ghi người sửa, giá trị cũ, mới, mới nhất trước; sửa trùng không ghi", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		for _, v := range []int{20, 20, 30} {
			h.clock.advance(time.Minute)
			if code, b := h.do(admin, http.MethodPut, "/v1/settings/recording.retentionDays", map[string]any{"value": v}); code != http.StatusOK {
				t.Fatalf("sửa %d: %d %v", v, code, b)
			}
		}
		code, b := h.do(admin, http.MethodGet, "/v1/settings/recording.retentionDays/history?size=10", nil)
		items, _ := b["items"].([]any)
		if code != http.StatusOK || len(items) != 2 {
			t.Fatalf("lịch sử: %d %v", code, b)
		}
		newest := items[0].(map[string]any)
		if newest["oldValue"] != 20.0 || newest["newValue"] != 30.0 || newest["changedBy"] != admin.sub ||
			!strings.HasSuffix(fmt.Sprint(newest["changedAt"]), "Z") {
			t.Errorf("lần sửa mới nhất: %v", newest)
		}
		if old := items[1].(map[string]any); old["oldValue"] != 15.0 || old["newValue"] != 20.0 {
			t.Errorf("lần sửa đầu: %v", old)
		}
		_, list := h.do(admin, http.MethodGet, "/v1/settings", nil)
		for _, it := range list["items"].([]any) {
			m := it.(map[string]any)
			if m["key"] == "recording.retentionDays" && (m["updatedAt"] == nil || m["updatedBy"] != admin.sub) {
				t.Errorf("listSettings sau khi sửa: %v", m)
			}
		}
	})

	t.Run("AC-P1.4 SC-002 queue.timeoutMinutes mới có hiệu lực không khởi động lại (BR-M1.8)", func(t *testing.T) {
		h := newHarness(t, pg, slot)
		if code, b := h.do(admin, http.MethodPut, "/v1/settings/queue.timeoutMinutes", map[string]any{"value": 2}); code != http.StatusOK {
			t.Fatalf("%d %v", code, b)
		}
		createSession(h, "class:set")
		h.settle()
		waiting := createSession(h, "class:set")
		h.clock.advance(2*time.Minute + time.Second) // quá 2 phút mới, chưa tới 10 phút mặc định
		h.settle()
		if phase := h.phaseOf(fmt.Sprint(waiting["id"])); phase != "FAILED" {
			t.Errorf("phiên chờ quá 2 phút ở pha %s, mong đợi FAILED (QUEUE_TIMEOUT)", phase)
		}
	})

	t.Run("spec 012 mục 6 reservation.leadMinutes chốt vào đặt trước khi tạo, đổi tham số không đổi khung giữ chỗ", func(t *testing.T) {
		h := newHarness(t, pg, 10*slot)
		start := nextMonth(h.clock.now())
		h.moveTo(start.Add(-24 * time.Hour))
		id := h.mustReserve(reservationBody("exam:lead", "class:lead", 1, start, time.Hour)) // chốt 15 phút
		if code, b := h.do(admin, http.MethodPut, "/v1/settings/reservation.leadMinutes", map[string]any{"value": 30}); code != http.StatusOK {
			t.Fatalf("%d %v", code, b)
		}
		// 20 phút trước giờ thi: chưa tới mốc giữ chỗ 15 phút đã chốt (với 30 phút mới thì đã giữ chỗ, BR-M1.32 từ chối).
		h.moveTo(start.Add(-20 * time.Minute))
		code, b := h.do(learning, http.MethodPatch, "/v1/reservations/"+id, map[string]any{
			"startsAt": start.Add(time.Hour).Format(time.RFC3339), "endsAt": start.Add(2 * time.Hour).Format(time.RFC3339)})
		if code != http.StatusOK {
			t.Errorf("đặt trước đã tạo bị áp thời gian giữ chỗ mới: %d %v", code, b)
		}
		// Đặt trước tạo sau khi đổi tham số dùng 30 phút.
		id2 := h.mustReserve(reservationBody("exam:lead2", "class:lead", 1, start.Add(5*time.Hour), time.Hour))
		h.moveTo(start.Add(5*time.Hour - 20*time.Minute))
		code, b = h.do(learning, http.MethodPatch, "/v1/reservations/"+id2, map[string]any{
			"startsAt": start.Add(7 * time.Hour).Format(time.RFC3339), "endsAt": start.Add(8 * time.Hour).Format(time.RFC3339)})
		if code != http.StatusConflict || b["code"] != "RESERVATION_STARTED" {
			t.Errorf("đặt trước mới không dùng thời gian giữ chỗ 30 phút: %d %v", code, b)
		}
	})
}
