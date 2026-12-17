package apitest

import (
	"context"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Spec 009 FR-006, FR-007, SC-003: getRecording cấp đường dẫn có chữ ký; tải không cần token; hết hạn, sửa chữ ký, sửa
// mã phiên bị từ chối; phiên đang chạy và bản ghi không còn trả 404.
func TestRecordingAPI(t *testing.T) {
	h := newHarness(t, testenv.Postgres(t), 10*slot)
	ctx := context.Background()
	learningRec := caller{sub: "service-account-learning", scopes: "runtime.recordings.read"}
	svc := caller{sub: "service-account-content", scopes: "runtime.sessions.write runtime.sessions.read"}
	id := createSession(h, "class:ban-ghi")["id"].(string)
	sid := uuid.MustParse(id)
	h.recorder.Output(sid, []byte("$ echo xin-chao\r\nxin-chao\r\n"))

	if code, b := h.do(learningRec, http.MethodGet, "/v1/sessions/"+id+"/recording", nil); code != http.StatusNotFound {
		t.Errorf("phiên đang chạy: %d %v", code, b)
	}
	if code, b := h.do(svc, http.MethodPost, "/v1/sessions/"+id+"/terminate", map[string]any{"reason": "COMPLETED"}); code != http.StatusOK {
		t.Fatal(code, b)
	}
	if err := h.recorder.Finish(ctx, sid); err != nil {
		t.Fatal(err)
	}
	if code, _ := h.do(svc, http.MethodGet, "/v1/sessions/"+id+"/recording", nil); code != http.StatusForbidden {
		t.Errorf("thiếu scope runtime.recordings.read: %d", code)
	}
	code, b := h.do(learningRec, http.MethodGet, "/v1/sessions/"+id+"/recording", nil)
	url, _ := b["url"].(string)
	if code != http.StatusOK || !strings.HasPrefix(url, h.srv.URL+"/v1/recordings/"+id+"?") {
		t.Fatalf("getRecording: %d %v", code, b)
	}
	exp, _ := time.Parse(time.RFC3339, b["expiresAt"].(string))
	if d := time.Until(exp); d < 4*time.Minute || d > 5*time.Minute+time.Second {
		t.Errorf("hết hạn sau %v", d)
	}

	get := func(u string) (*http.Response, string) {
		res, err := http.Get(u) // không token
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		body, _ := io.ReadAll(res.Body)
		return res, string(body)
	}
	res, body := get(url)
	if res.StatusCode != http.StatusOK || res.Header.Get("Content-Type") != "application/x-asciicast" ||
		!strings.Contains(body, `"version":2`) || !strings.Contains(body, "xin-chao") {
		t.Fatalf("tải bản ghi: %d %s", res.StatusCode, body)
	}
	for _, hd := range []string{"Cache-Control", "X-Content-Type-Options", "Content-Disposition", "Referrer-Policy"} {
		if res.Header.Get(hd) == "" {
			t.Errorf("thiếu header %s", hd)
		}
	}

	expired, _ := h.signer.URL(sid, time.Now().Add(-10*time.Minute))
	other, _ := h.signer.URL(uuid.New(), time.Now())
	for name, u := range map[string]string{
		"hết hạn":              expired,
		"sửa chữ ký":           url[:len(url)-1] + map[bool]string{true: "0", false: "1"}[url[len(url)-1] != '0'],
		"sửa mã phiên":         strings.Replace(url, id, uuid.NewString(), 1),
		"chữ ký sai định dạng": strings.Split(url, "&sig=")[0] + "&sig=abc",
	} {
		if res, _ := get(u); res.StatusCode != http.StatusForbidden && res.StatusCode != http.StatusBadRequest {
			t.Errorf("%s: %d", name, res.StatusCode)
		}
	}
	// Chữ ký đúng cho phiên không có bản ghi: 404 (chỉ khi chữ ký đúng mới biết bản ghi có hay không).
	if res, _ := get(other); res.StatusCode != http.StatusNotFound {
		t.Errorf("phiên không có bản ghi: %d", res.StatusCode)
	}
}
