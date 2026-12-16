package apitest

import (
	"context"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Kiểm thử hồi quy cho các lỗi tìm thấy khi review toàn bộ M1 ngày 16/12/2026.
func TestSecurityRegressions(t *testing.T) {
	pg := testenv.Postgres(t)
	h := newHarness(t, pg, 0)

	t.Run("API-N1 số có số mũ rất lớn bị từ chối nhanh", func(t *testing.T) {
		for _, body := range []string{`{"minutes":1e6000000}`, `{"minutes":1e600000000}`} {
			req, _ := http.NewRequest(http.MethodPost, h.srv.URL+"/v1/sessions/00000000-0000-4000-8000-000000000001/extend",
				strings.NewReader(body))
			req.Header.Set("Content-Type", "application/json")
			req.Header.Set("X-Sub", student.sub)
			start := time.Now()
			res, err := http.DefaultClient.Do(req)
			if err != nil {
				t.Fatal(err)
			}
			_ = res.Body.Close()
			if d := time.Since(start); d > 2*time.Second || res.StatusCode != http.StatusBadRequest {
				t.Errorf("%s: mã %d sau %v, mong đợi 400 trong 2 giây", body, res.StatusCode, d)
			}
		}
	})

	t.Run("API-N2 BR-M1.21 dịch vụ không ghi đè được tài khoản gốc đã có", func(t *testing.T) {
		if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:goc", map[string]any{
			"weeklyMinutes": 600, "maxConcurrentSessions": 10, "monthlyReservationSlotHours": 100}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		for _, ref := range []string{"instructor:goc", "system:lab-ci"} {
			if ref == "system:lab-ci" {
				if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/"+ref, map[string]any{
					"weeklyMinutes": 1000, "maxConcurrentSessions": 20}); code != http.StatusOK {
					t.Fatal(code, b)
				}
			}
			code, b := h.do(learning, http.MethodPut, "/v1/quota-accounts/"+ref, map[string]any{
				"parentRef": "instructor:khac", "weeklyMinutes": 5000, "maxConcurrentSessions": 500})
			if code != http.StatusForbidden || b["code"] != "FORBIDDEN" {
				t.Errorf("%s: mong đợi 403 FORBIDDEN, nhận %d %v", ref, code, b)
			}
			_, acc := h.do(admin, http.MethodGet, "/v1/quota-accounts/"+ref, nil)
			if acc["parentRef"] != nil {
				t.Errorf("%s bị đổi thành tài khoản con: %v", ref, acc)
			}
		}
		_, acc := h.do(admin, http.MethodGet, "/v1/quota-accounts/instructor:goc", nil)
		if num(acc, "monthlyReservationSlotHours") != 100 {
			t.Errorf("mất ngân sách đặt trước: %v", acc)
		}
	})

	t.Run("BR-M1.21 M3 nhận tài khoản lớp do M1 tự tạo làm tài khoản con", func(t *testing.T) {
		// Quyết định 16/12/2026: phiên dùng class:X trước khi M3 tạo lớp làm M1 tự tạo class:X là tài khoản gốc (spec 006
		// FR-009); M3 vẫn chuyển được nó thành tài khoản con, còn tài khoản gốc do ADMIN đặt thì không.
		if _, err := h.store.Pool.Exec(context.Background(), `INSERT INTO quota_accounts (ref, weekly_minutes,
			max_concurrent_sessions, monthly_reservation_slot_hours, auto_created) VALUES ('class:tu-tao', 6000, 60, 300, true)`); err != nil {
			t.Fatal(err)
		}
		if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:cua-lop", map[string]any{
			"weeklyMinutes": 600, "maxConcurrentSessions": 10}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		code, b := h.do(learning, http.MethodPut, "/v1/quota-accounts/class:tu-tao", map[string]any{
			"parentRef": "instructor:cua-lop", "weeklyMinutes": 300, "maxConcurrentSessions": 5})
		if code != http.StatusOK || b["parentRef"] != "instructor:cua-lop" {
			t.Fatalf("mong đợi 200 và tài khoản thành con, nhận %d %v", code, b)
		}
		// Sau khi được ghi rõ, tài khoản không còn là tài khoản tự tạo.
		var auto bool
		_ = h.store.Pool.QueryRow(context.Background(), `SELECT auto_created FROM quota_accounts WHERE ref = 'class:tu-tao'`).Scan(&auto)
		if auto {
			t.Error("tài khoản vẫn đánh dấu tự tạo sau khi M3 ghi")
		}
	})
}
