package metrics_test

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/prometheus/client_golang/prometheus/testutil"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
)

func TestHTTP(t *testing.T) {
	inner := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/v1/sessions" {
			metrics.SetOperation(r.Context(), "createSession") // router đổi tên Go sang operationId
			w.WriteHeader(http.StatusCreated)
			return
		}
		http.NotFound(w, r)
	})
	h := metrics.HTTP(inner)
	created := testutil.ToFloat64(metrics.HTTPRequests.WithLabelValues("createSession", "201"))
	none := testutil.ToFloat64(metrics.HTTPRequests.WithLabelValues("none", "404"))
	for _, p := range []string{"/v1/sessions", "/v1/khong-co", "/healthz"} {
		h.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodPost, p, nil))
	}
	if got := testutil.ToFloat64(metrics.HTTPRequests.WithLabelValues("createSession", "201")) - created; got != 1 {
		t.Errorf("spec 011 FR-003 yêu cầu có operation: tăng %v", got)
	}
	if got := testutil.ToFloat64(metrics.HTTPRequests.WithLabelValues("none", "404")) - none; got != 1 {
		t.Errorf("spec 011 FR-004 yêu cầu không tới operation mang nhãn none: tăng %v", got)
	}
	if n := testutil.CollectAndCount(metrics.HTTPRequests); n != 2 {
		t.Errorf("spec 011 FR-004 /healthz không được đo, đường dẫn không thành nhãn: %d chuỗi", n)
	}
	metrics.SetOperation(context.Background(), "x") // ngoài yêu cầu đang đo: không làm gì
}

func TestExecResult(t *testing.T) {
	for _, c := range []struct {
		code    int
		timeout bool
		err     error
		want    string
	}{{0, false, nil, "ok"}, {1, false, nil, "failed"}, {-1, true, nil, "timeout"}, {0, false, io.EOF, "error"}} {
		if got := metrics.ExecResult(c.code, c.timeout, c.err); got != c.want {
			t.Errorf("ExecResult(%d, %v, %v) = %s, mong đợi %s", c.code, c.timeout, c.err, got, c.want)
		}
	}
}

func TestHandler(t *testing.T) {
	metrics.DeadLettered.WithLabelValues("runtime.events")
	rec := httptest.NewRecorder()
	metrics.Handler().ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/metrics", nil))
	body := rec.Body.String()
	for _, want := range []string{"crucible_terminal_connections{mode=\"INTERACTIVE\"} 0", "crucible_events_dead_lettered_total", "go_goroutines"} {
		if !strings.Contains(body, want) {
			t.Errorf("spec 011 FR-001 /metrics thiếu %q", want)
		}
	}
}
