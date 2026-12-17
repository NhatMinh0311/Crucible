package apitest

import (
	"context"
	"fmt"
	"net/http"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func TestResourceViolations(t *testing.T) {
	pg := testenv.Postgres(t)

	t.Run("AC-R5.3 quản trị xem lần phát hiện theo người dùng, mới nhất trước; vai trò khác 403", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		a, b := createSession(h, "class:v"), createSession(h, "class:v")
		ownerA := uuid.MustParse(fmt.Sprint(a["ownerUserId"]))
		base := time.Date(2026, 12, 17, 3, 0, 0, 0, time.UTC)
		for i, s := range []map[string]any{a, b, a} {
			v := store.Violation{ID: uuid.New(), SessionID: uuid.MustParse(fmt.Sprint(s["id"])),
				OwnerUserID: uuid.MustParse(fmt.Sprint(s["ownerUserId"])), Priority: "PRACTICE",
				DetectedAt: base.Add(time.Duration(i) * time.Hour), CPURatio: 0.95, Action: "WARNED"}
			if err := store.InsertViolation(context.Background(), h.store.Pool, v); err != nil {
				t.Fatal(err)
			}
		}
		if code, _ := h.do(student, http.MethodGet, "/v1/resource-violations", nil); code != http.StatusForbidden {
			t.Errorf("học viên: %d", code)
		}
		code, body := h.do(admin, http.MethodGet, "/v1/resource-violations?ownerUserId="+ownerA.String(), nil)
		items, _ := body["items"].([]any)
		if code != http.StatusOK || len(items) != 2 {
			t.Fatalf("lọc theo người dùng: %d %v", code, body)
		}
		first := items[0].(map[string]any)
		if first["detectedAt"] != base.Add(2*time.Hour).Format(time.RFC3339) || first["action"] != "WARNED" ||
			first["cpuRatio"] != 0.95 || first["ownerUserId"] != ownerA.String() {
			t.Errorf("mới nhất trước: %v", first)
		}
		_, body = h.do(admin, http.MethodGet, "/v1/resource-violations?limit=1&since="+base.Add(time.Hour).Format(time.RFC3339), nil)
		if items, _ := body["items"].([]any); len(items) != 1 {
			t.Errorf("since, limit: %v", body)
		}
	})
}
