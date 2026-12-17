package apitest

import (
	"net/http"
	"testing"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Trình duyệt mã hóa ':' của mã tham chiếu trên đường dẫn thành %3A (encodeURIComponent); máy chủ phải chấp nhận như
// dạng chưa mã hóa. %2F không được giải mã thành dấu / để đổi đường dẫn.
func TestPathRefPercentEncoded(t *testing.T) {
	h := newHarness(t, testenv.Postgres(t), 4*slot)
	body := map[string]any{"weeklyMinutes": 60, "maxConcurrentSessions": 60, "monthlyReservationSlotHours": 300}
	code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/demo%3A287c2a3d-9012-4b79-9e5f-05a98da5da95", body)
	if code != http.StatusOK || b["quotaAccountRef"] != "demo:287c2a3d-9012-4b79-9e5f-05a98da5da95" {
		t.Fatalf("PUT mã có %%3A: %d %v", code, b)
	}
	code, b = h.do(admin, http.MethodGet, "/v1/quota-accounts/demo%3a287c2a3d-9012-4b79-9e5f-05a98da5da95", nil)
	if code != http.StatusOK || num(b, "weeklyMinutes") != 60 {
		t.Fatalf("GET mã có %%3a: %d %v", code, b)
	}
	if code, b := h.do(admin, http.MethodGet, "/v1/quota-accounts/demo%2Fx", nil); code == http.StatusOK {
		t.Errorf("%%2F không được thành dấu /: %d %v", code, b)
	}
	for _, enc := range []string{"%2F", "%2f"} {
		if code, _ := h.do(admin, http.MethodGet, "/v1/settings/queue.timeoutMinutes"+enc+"history", nil); code == http.StatusOK {
			t.Errorf("%s trong khóa tham số không được định tuyến sang /history", enc)
		}
	}
}
