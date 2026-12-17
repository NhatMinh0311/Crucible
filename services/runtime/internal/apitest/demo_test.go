package apitest

import (
	"fmt"
	"net/http"
	"strings"
	"testing"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Spec 018 SC-001: lệnh kiểm tra và nhật ký sự kiện cho ADMIN (phục vụ trình diễn).
func TestDemoAPI(t *testing.T) {
	pg := testenv.Postgres(t)
	execBody := map[string]any{"purpose": "CHECK", "script": "true", "timeoutSeconds": 5}

	t.Run("FR-001 ADMIN chạy lệnh kiểm tra trên phiên của mình; phiên người khác 404; không quyền 403", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		_, b := h.do(admin, http.MethodPost, "/v1/sessions", adminSessionBody(admin.sub, nil), "Idempotency-Key", newKey())
		mine := b["id"].(string)
		other := createSession(h, "class:khac")["id"].(string)
		h.waitPhases(map[string]int{"READY": 2})
		if code, b := h.do(admin, http.MethodPost, "/v1/sessions/"+mine+"/exec", execBody); code != http.StatusOK || b["exitCode"] != 0.0 {
			t.Errorf("ADMIN chạy lệnh trên phiên của mình: %d %v", code, b)
		}
		if code, b := h.do(admin, http.MethodPost, "/v1/sessions/"+other+"/exec", execBody); code != http.StatusNotFound {
			t.Errorf("ADMIN chạy lệnh trên phiên người khác: %d %v", code, b)
		}
		if code, _ := h.do(student, http.MethodPost, "/v1/sessions/"+mine+"/exec", execBody); code != http.StatusForbidden {
			t.Errorf("học viên không có scope: %d", code)
		}
		// Phiên thật mà quản trị viên là chủ (không có nhãn sandbox): không chạy lệnh được.
		real := createSession(h, "class:that", map[string]any{"ownerUserId": admin.sub, "priority": "EXAM"})["id"].(string)
		h.waitPhases(map[string]int{"READY": 3})
		if code, b := h.do(admin, http.MethodPost, "/v1/sessions/"+real+"/exec", execBody); code != http.StatusNotFound {
			t.Errorf("ADMIN chạy lệnh trên phiên thật của mình: %d %v", code, b)
		}
		// Phiên thử của quản trị viên khác: không chạy lệnh được (điều kiện chủ phiên).
		admin2 := caller{sub: "33333333-3333-3333-3333-333333333333", roles: "ADMIN"}
		_, b2 := h.do(admin2, http.MethodPost, "/v1/sessions", adminSessionBody(admin2.sub, nil), "Idempotency-Key", newKey())
		other2 := b2["id"].(string)
		h.waitPhases(map[string]int{"READY": 4})
		if code, b := h.do(admin, http.MethodPost, "/v1/sessions/"+other2+"/exec", execBody); code != http.StatusNotFound {
			t.Errorf("ADMIN chạy lệnh trên phiên thử của ADMIN khác: %d %v", code, b)
		}
		content := caller{sub: "service-account-content", scopes: "runtime.exec"}
		if code, b := h.do(content, http.MethodPost, "/v1/sessions/"+other+"/exec", execBody); code != http.StatusOK {
			t.Errorf("scope runtime.exec giữ quyền cũ: %d %v", code, b)
		}
	})

	t.Run("FR-002 nhật ký sự kiện theo thứ tự ghi, sổ giờ máy sau khi kết thúc, chỉ ADMIN", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		_, b := h.do(admin, http.MethodPost, "/v1/sessions", adminSessionBody(admin.sub, nil), "Idempotency-Key", newKey())
		id := b["id"].(string)
		h.waitPhases(map[string]int{"READY": 1})
		code, b := h.do(admin, http.MethodGet, "/v1/sessions/"+id+"/events", nil)
		items, _ := b["items"].([]any)
		if code != http.StatusOK || len(items) < 1 || items[0].(map[string]any)["type"] != "runtime.session.ready" || b["usage"] != nil {
			t.Fatalf("nhật ký khi đang chạy: %d %v", code, b)
		}
		first := items[0].(map[string]any)
		if data, _ := first["data"].(map[string]any); data["sessionId"] != id || !strings.HasSuffix(first["createdAt"].(string), "Z") {
			t.Errorf("sự kiện ready: %v", first)
		}
		h.do(admin, http.MethodPost, "/v1/sessions/"+id+"/terminate", map[string]any{"reason": "ADMIN"})
		_, b = h.do(admin, http.MethodGet, "/v1/sessions/"+id+"/events", nil)
		items, _ = b["items"].([]any)
		for i := 1; i < len(items); i++ {
			if num(items[i].(map[string]any), "sequence") <= num(items[i-1].(map[string]any), "sequence") {
				t.Errorf("sự kiện không theo sequence tăng dần: %v", items)
			}
		}
		last := items[len(items)-1].(map[string]any)
		usage, _ := b["usage"].(map[string]any)
		if last["type"] != "runtime.session.terminated" || usage == nil || usage["quotaAccountRef"] != "demo:admin" ||
			!strings.HasSuffix(fmt.Sprint(usage["weekStartsAt"]), "T17:00:00Z") {
			t.Errorf("sau khi kết thúc: cuối %v, sổ %v", last["type"], usage)
		}
		if code, _ := h.do(learning, http.MethodGet, "/v1/sessions/"+id+"/events", nil); code != http.StatusForbidden {
			t.Errorf("không phải ADMIN: %d", code)
		}
		if code, _ := h.do(admin, http.MethodGet, "/v1/sessions/00000000-0000-4000-8000-000000000000/events", nil); code != http.StatusNotFound {
			t.Errorf("phiên không tồn tại: %d", code)
		}
	})
}
