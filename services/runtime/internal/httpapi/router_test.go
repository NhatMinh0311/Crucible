package httpapi

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/prometheus/client_golang/prometheus/testutil"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
)

// CR-DOC-03 mục 3.4: thân yêu cầu vượt 1 MiB trả 413 PAYLOAD_TOO_LARGE với mọi Content-Type; body lỗi có traceId
// trùng mã truy vết của bên gọi (ADR-0012).
func TestPayloadTooLargeAndTraceID(t *testing.T) {
	h, err := NewHandler(Unimplemented{}, Options{})
	if err != nil {
		t.Fatal(err)
	}
	const tp = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
	for _, ct := range []string{"application/json", "text/plain", "Application/JSON"} {
		big := `{"x":"` + strings.Repeat("a", 2<<20) + `"}`
		req := httptest.NewRequest(http.MethodPost, "/v1/sessions", strings.NewReader(big))
		req.Header.Set("Content-Type", ct)
		req.Header.Set("Idempotency-Key", "6f1c1c1e-1111-4a4a-8b8b-000000000001")
		req.Header.Set("traceparent", tp)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		var body struct {
			Code    string `json:"code"`
			TraceID string `json:"traceId"`
		}
		_ = json.Unmarshal(rec.Body.Bytes(), &body)
		if rec.Code != http.StatusRequestEntityTooLarge || body.Code != "PAYLOAD_TOO_LARGE" {
			t.Errorf("%s: %d %s", ct, rec.Code, rec.Body.String())
		}
		if body.TraceID != "4bf92f3577b34da6a3ce929d0e0e4736" {
			t.Errorf("%s: traceId = %q", ct, body.TraceID)
		}
	}
	// Không có traceparent: dịch vụ tạo mã truy vết mới.
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/v1/khong-co", nil))
	var body struct {
		TraceID string `json:"traceId"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &body)
	if rec.Code != http.StatusNotFound || len(body.TraceID) != 32 {
		t.Errorf("404: %d %s", rec.Code, rec.Body.String())
	}
}

// spec 011 FR-003: chỉ số yêu cầu API mang operationId của hợp đồng, không mang đường dẫn có mã phiên.
func TestMetricsOperation(t *testing.T) {
	h, err := NewHandler(Unimplemented{}, Options{})
	if err != nil {
		t.Fatal(err)
	}
	before := testutil.ToFloat64(metrics.HTTPRequests.WithLabelValues("GetSession", "501"))
	h.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, "/v1/sessions/6f1c1c1e-1111-4a4a-8b8b-000000000001", nil))
	if got := testutil.ToFloat64(metrics.HTTPRequests.WithLabelValues("GetSession", "501")) - before; got != 1 {
		t.Errorf("crucible_http_requests_total{operation=GetSession,code=501} tăng %v", got)
	}
}
