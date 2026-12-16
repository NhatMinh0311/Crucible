package apitest

import (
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
}
