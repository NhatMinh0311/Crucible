package httpapi

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestIntegralNumbers(t *testing.T) {
	for in, want := range map[string]string{
		`{"minutes":10.0}`:                      `{"minutes":10}`,
		`{"a":[1e1,2.5,{"b":3.00}],"c":"10.0"}`: `{"a":[10,2.5,{"b":3}],"c":"10.0"}`,
		`{"minutes":15}`:                        `{"minutes":15}`,
	} {
		var v any
		dec := json.NewDecoder(stringsReader(in))
		dec.UseNumber()
		if err := dec.Decode(&v); err != nil {
			t.Fatal(err)
		}
		integralNumbers(&v)
		got, _ := json.Marshal(v)
		if string(got) != want {
			t.Errorf("%s: mong đợi %s, nhận %s", in, want, got)
		}
	}
}

func stringsReader(s string) *strings.Reader { return strings.NewReader(s) }

// Số có số mũ rất lớn không được đổi sang số nguyên bằng số học độ chính xác tùy ý: một yêu cầu như vậy từng làm
// runtime-api treo CPU hàng chục giây và vượt giới hạn bộ nhớ của container (review M1, API-N1).
func TestIntegralNumbersHugeExponent(t *testing.T) {
	for _, in := range []string{`{"minutes":1e6000000}`, `{"minutes":1e1000000000}`, `{"minutes":-1e999999999}`,
		`{"minutes":123456789012345678901234567890.0}`} {
		var v any
		dec := json.NewDecoder(stringsReader(in))
		dec.UseNumber()
		if err := dec.Decode(&v); err != nil {
			t.Fatal(err)
		}
		start := time.Now()
		if integralNumbers(&v) {
			t.Errorf("%s: không được viết lại", in)
		}
		if d := time.Since(start); d > 100*time.Millisecond {
			t.Errorf("%s: mất %v", in, d)
		}
	}
}

// Giới hạn kích thước áp cho mọi thân yêu cầu, không chỉ khi Content-Type đúng chữ thường application/json.
func TestNormalizeJSONLimitsEveryBody(t *testing.T) {
	var read int
	h := normalizeJSON(http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		n, _ := io.Copy(io.Discard, r.Body)
		read = int(n)
	}))
	for _, ct := range []string{"text/plain", "Application/JSON"} {
		req := httptest.NewRequest(http.MethodPost, "/v1/sessions", strings.NewReader(strings.Repeat("a", 3<<20)))
		req.Header.Set("Content-Type", ct)
		h.ServeHTTP(httptest.NewRecorder(), req)
		if read > maxBody {
			t.Errorf("%s: đọc được %d byte, vượt %d", ct, read, maxBody)
		}
	}
}
