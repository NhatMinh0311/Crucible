package apitest

import (
	"net/http"
	"strings"
	"testing"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Hợp đồng runtime-api, RenderedEnvironment: tổng kích thước tệp và setup không vượt 256 KiB (review M1, P2).
func TestEnvironmentSizeLimit(t *testing.T) {
	h := newHarness(t, testenv.Postgres(t), 10*slot)
	svc := caller{sub: "service-account-content", scopes: "runtime.sessions.write runtime.sessions.read"}
	body := func(setup, content int) map[string]any {
		env := map[string]any{"image": "img/lab:1", "profile": "small", "ttlMinutes": 60, "idleMinutes": 15,
			"maxExtensionMinutes": 0, "network": "none", "setup": strings.Repeat("#", setup),
			"files": []map[string]any{{"path": "/root/a.txt", "content": strings.Repeat("a", content), "mode": "0644"}}}
		return map[string]any{"ownerUserId": uuid.NewString(), "priority": "PRACTICE", "quotaAccountRef": "class:size",
			"environment": env}
	}
	if code, b := h.do(svc, http.MethodPost, "/v1/sessions", body(64<<10, 193<<10), "Idempotency-Key", newKey()); code != http.StatusBadRequest {
		t.Errorf("tệp và setup 257 KiB: %d %v", code, b)
	}
	if code, b := h.do(svc, http.MethodPost, "/v1/sessions", body(64<<10, 192<<10), "Idempotency-Key", newKey()); code != http.StatusAccepted {
		t.Errorf("tệp và setup đúng 256 KiB: %d %v", code, b)
	}
}
