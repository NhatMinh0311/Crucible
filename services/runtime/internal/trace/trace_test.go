package trace

import (
	"bytes"
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"
)

// ADR-0012: traceparent của bên gọi được giữ mã truy vết, giá trị sai bị thay bằng mã mới.
func TestTraceparent(t *testing.T) {
	const in = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
	c, ok := Parse(in)
	if !ok || c.String() != in {
		t.Fatalf("Parse(%q) = %+v, %v", in, c, ok)
	}
	for _, bad := range []string{"", "00-0000000000000000000000000000000-00f067aa0ba902b7-01",
		"00-00000000000000000000000000000000-00f067aa0ba902b7-01", "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
		"00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01", "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01",
		"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-zz"} {
		if _, ok := Parse(bad); ok {
			t.Errorf("Parse(%q) nhận giá trị sai", bad)
		}
	}
	child := FromHeader(in)
	if child.TraceID != c.TraceID || child.SpanID == c.SpanID {
		t.Errorf("FromHeader: %+v", child)
	}
	if n := FromHeader("rác"); len(n.TraceID) != 32 || len(n.SpanID) != 16 {
		t.Errorf("FromHeader tạo mới: %+v", n)
	}
}

// ADR-0012: log của yêu cầu có trace_id trùng mã truy vết của bên gọi.
func TestLogHasTraceID(t *testing.T) {
	var buf bytes.Buffer
	log := slog.New(LogHandler{slog.NewJSONHandler(&buf, nil)}).With("svc", "runtime-api")
	h := Middleware(http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		log.InfoContext(r.Context(), "xử lý")
	}))
	req := httptest.NewRequest(http.MethodGet, "/", nil)
	req.Header.Set(Header, "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
	h.ServeHTTP(httptest.NewRecorder(), req)
	var rec map[string]any
	if err := json.Unmarshal(buf.Bytes(), &rec); err != nil {
		t.Fatal(err)
	}
	if rec["trace_id"] != "4bf92f3577b34da6a3ce929d0e0e4736" || rec["svc"] != "runtime-api" {
		t.Errorf("bản ghi log: %v", rec)
	}
	buf.Reset()
	log.InfoContext(context.Background(), "không có truy vết")
	if bytes.Contains(buf.Bytes(), []byte("trace_id")) {
		t.Errorf("log ngoài yêu cầu có trace_id: %s", buf.String())
	}
}
