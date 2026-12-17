package events

import (
	"encoding/json"
	"testing"
)

// ADR-0012: sự kiện nhận được xử lý tiếp với mã truy vết của nó; traceparent thiếu, sai hoặc không phải chuỗi thì tạo mã
// mới và sự kiện vẫn được xử lý (review PR #73).
func TestTraceOf(t *testing.T) {
	const tp = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
	if got := traceOf([]byte(`{"id":"x","traceparent":"` + tp + `"}`)); got.TraceID != "4bf92f3577b34da6a3ce929d0e0e4736" {
		t.Errorf("giữ mã truy vết: %+v", got)
	}
	for _, body := range []string{`{"traceparent":42}`, `{"traceparent":"rác"}`, `{}`, `không phải JSON`} {
		if got := traceOf([]byte(body)); len(got.TraceID) != 32 {
			t.Errorf("%s: mã truy vết mới %+v", body, got)
		}
	}
	var e Incoming
	if err := json.Unmarshal([]byte(`{"id":"6f1c1c1e-1111-4a4a-8b8b-000000000001","traceparent":42}`), &e); err != nil {
		t.Errorf("traceparent không phải chuỗi làm sự kiện hỏng: %v", err)
	}
}
