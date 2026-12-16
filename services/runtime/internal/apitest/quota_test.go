package apitest

import (
	"net/http"
	"sync"
	"testing"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func newKey() string { return uuid.NewString() }

func TestQuotaAccounts(t *testing.T) {
	pg := testenv.Postgres(t)

	t.Run("AC-R2.6 BR-M1.18 hai lớp chia đồng thời vượt trần, đúng một yêu cầu thành công", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:a", map[string]any{
			"weeklyMinutes": 600, "maxConcurrentSessions": 10}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		var wg sync.WaitGroup
		codes := make([]int, 2)
		for i, ref := range []string{"class:c1", "class:c2"} {
			wg.Go(func() {
				codes[i], _ = h.do(learning, http.MethodPut, "/v1/quota-accounts/"+ref, map[string]any{
					"parentRef": "instructor:a", "weeklyMinutes": 400, "maxConcurrentSessions": 5})
			})
		}
		wg.Wait()
		if !(codes[0] == 200 && codes[1] == 422 || codes[0] == 422 && codes[1] == 200) {
			t.Fatalf("mã trả về %v, mong đợi một 200 và một 422", codes)
		}
		_, again := h.do(learning, http.MethodPut, "/v1/quota-accounts/class:c3", map[string]any{
			"parentRef": "instructor:a", "weeklyMinutes": 201, "maxConcurrentSessions": 5})
		if again["code"] != "QUOTA_CEILING_EXCEEDED" {
			t.Errorf("lớp thứ ba vượt phần còn lại: %v", again)
		}
	})

	t.Run("BR-M1.18 giảm trần dưới phần đã chia bị từ chối", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:b", map[string]any{"weeklyMinutes": 600, "maxConcurrentSessions": 10})
		h.do(learning, http.MethodPut, "/v1/quota-accounts/class:b1", map[string]any{"parentRef": "instructor:b", "weeklyMinutes": 500, "maxConcurrentSessions": 5})
		code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:b", map[string]any{"weeklyMinutes": 400, "maxConcurrentSessions": 10})
		if code != http.StatusUnprocessableEntity || b["code"] != "QUOTA_CEILING_EXCEEDED" {
			t.Fatalf("%d %v", code, b)
		}
	})

	t.Run("AC-R2.8 BR-M1.21 scope runtime.quota.write không ghi được trần của giảng viên", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		if code, _ := h.do(learning, http.MethodPut, "/v1/quota-accounts/instructor:c", map[string]any{
			"weeklyMinutes": 99999, "maxConcurrentSessions": 500}); code != http.StatusForbidden {
			t.Fatalf("ghi tài khoản gốc bằng scope: %d", code)
		}
		h.do(learning, http.MethodPut, "/v1/quota-accounts/class:c1", map[string]any{"parentRef": "instructor:c", "weeklyMinutes": 100, "maxConcurrentSessions": 5})
		if code, _ := h.do(learning, http.MethodPut, "/v1/quota-accounts/instructor:c", map[string]any{
			"parentRef": "instructor:khac", "weeklyMinutes": 1, "maxConcurrentSessions": 1}); code != http.StatusForbidden {
			t.Fatalf("biến trần đã có lớp thành tài khoản con: %d", code)
		}
		if code, _ := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:c", map[string]any{
			"weeklyMinutes": 7000, "maxConcurrentSessions": 70, "monthlyReservationSlotHours": 500}); code != http.StatusOK {
			t.Fatalf("ADMIN ghi trần: %d", code)
		}
		if code, _ := h.do(student, http.MethodGet, "/v1/quota-accounts/instructor:c", nil); code != http.StatusForbidden {
			t.Fatalf("người dùng thường đọc hạn mức: %d", code)
		}
	})

	t.Run("BR-M1.21 tài khoản cha chưa có được tạo với giá trị mặc định", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		code, b := h.do(learning, http.MethodPut, "/v1/quota-accounts/class:d1", map[string]any{
			"parentRef": "instructor:d", "weeklyMinutes": 300, "maxConcurrentSessions": 5})
		if code != http.StatusOK || b["parentRef"] != "instructor:d" {
			t.Fatal(code, b)
		}
		_, parent := h.do(learning, http.MethodGet, "/v1/quota-accounts/instructor:d", nil)
		if num(parent, "weeklyMinutes") != 6000 || num(parent, "maxConcurrentSessions") != 60 ||
			num(parent, "monthlyReservationSlotHours") != 300 || num(parent, "allocatedWeeklyMinutes") != 300 {
			t.Fatalf("tài khoản cha: %v", parent)
		}
	})

	t.Run("FR-011 mức sử dụng của tài khoản", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		h.do(learning, http.MethodPut, "/v1/quota-accounts/class:e1", map[string]any{"parentRef": "instructor:e", "weeklyMinutes": 300, "maxConcurrentSessions": 5})
		h.do(learning, http.MethodPut, "/v1/quota-accounts/class:e2", map[string]any{"parentRef": "instructor:e", "weeklyMinutes": 200, "maxConcurrentSessions": 5})
		createSession(h, "class:e1")
		_, child := h.do(learning, http.MethodGet, "/v1/quota-accounts/class:e1", nil)
		if num(child, "activeSessions") != 1 || child["monthlyReservationSlotHours"] != nil || child["weekStartsAt"] == nil {
			t.Errorf("lớp: %v", child)
		}
		_, root := h.do(admin, http.MethodGet, "/v1/quota-accounts/instructor:e", nil)
		if num(root, "activeSessions") != 1 || num(root, "allocatedWeeklyMinutes") != 500 || root["usedReservationSlotHoursThisMonth"] == nil {
			t.Errorf("trần: %v", root)
		}
		_, list := h.do(learning, http.MethodGet, "/v1/quota-accounts?parentRef=instructor:e", nil)
		if items, _ := list["items"].([]any); len(items) != 2 {
			t.Errorf("danh sách lớp: %v", list)
		}
		_, roots := h.do(admin, http.MethodGet, "/v1/quota-accounts?rootOnly=true", nil)
		if items, _ := roots["items"].([]any); len(items) != 1 {
			t.Errorf("danh sách trần: %v", roots)
		}
		if code, _ := h.do(admin, http.MethodGet, "/v1/quota-accounts/class:khong-co", nil); code != http.StatusNotFound {
			t.Errorf("tài khoản không có: %d", code)
		}
	})

	t.Run("tài khoản con không có ngân sách đặt trước, cha phải là tài khoản gốc", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		h.do(learning, http.MethodPut, "/v1/quota-accounts/class:f1", map[string]any{"parentRef": "instructor:f", "weeklyMinutes": 10, "maxConcurrentSessions": 1})
		if code, _ := h.do(learning, http.MethodPut, "/v1/quota-accounts/class:f2", map[string]any{
			"parentRef": "instructor:f", "weeklyMinutes": 10, "maxConcurrentSessions": 1, "monthlyReservationSlotHours": 5}); code != http.StatusBadRequest {
			t.Errorf("ngân sách ở tài khoản con: %d", code)
		}
		if code, _ := h.do(learning, http.MethodPut, "/v1/quota-accounts/class:f3", map[string]any{
			"parentRef": "class:f1", "weeklyMinutes": 1, "maxConcurrentSessions": 1}); code != http.StatusBadRequest {
			t.Errorf("ba cấp: %d", code)
		}
	})
}

func createSession(h *harness, quotaRef string, extra ...map[string]any) map[string]any {
	h.t.Helper()
	body := map[string]any{"ownerUserId": uuid.NewString(), "priority": "PRACTICE", "quotaAccountRef": quotaRef,
		"environment": map[string]any{"image": "img/lab:1", "profile": "small", "ttlMinutes": 60, "idleMinutes": 15,
			"maxExtensionMinutes": 0, "network": "none"}}
	for _, e := range extra {
		for k, v := range e {
			body[k] = v
		}
	}
	code, b := h.do(caller{sub: "service-account-content", scopes: "runtime.sessions.write runtime.sessions.read"},
		http.MethodPost, "/v1/sessions", body, "Idempotency-Key", newKey())
	if code != http.StatusAccepted {
		h.t.Fatalf("tạo phiên: %d %v", code, b)
	}
	return b
}
