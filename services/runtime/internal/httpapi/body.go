package httpapi

import (
	"bytes"
	"encoding/json"
	"io"
	"math"
	"net/http"
	"strconv"
	"strings"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
)

// maxBody giới hạn kích thước yêu cầu; đặc tả môi trường tối đa 256 KiB (RenderedEnvironment).
const maxBody = 1 << 20

// normalizeJSON giới hạn kích thước mọi thân yêu cầu và viết lại số nguyên ở dạng thập phân (10.0, 1e1) thành 10. JSON
// Schema coi các giá trị này là số nguyên nhưng encoding/json của Go không đọc được vào kiểu int. Giới hạn áp cho mọi
// Content-Type: bộ kiểm tra yêu cầu đọc hết thân trước khi xét Content-Type.
func normalizeJSON(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Body == nil {
			next.ServeHTTP(w, r)
			return
		}
		r.Body = http.MaxBytesReader(w, r.Body, maxBody)
		if !strings.HasPrefix(strings.ToLower(r.Header.Get("Content-Type")), "application/json") {
			next.ServeHTTP(w, r)
			return
		}
		raw, err := io.ReadAll(r.Body)
		if tooLarge(err) {
			problem.Write(w, r, problem.ErrPayloadTooLarge)
			return
		}
		if err != nil {
			problem.Write(w, r, problem.Validation("thân yêu cầu không đọc được"))
			return
		}
		dec := json.NewDecoder(bytes.NewReader(raw))
		dec.UseNumber()
		var v any
		if dec.Decode(&v) == nil {
			if changed := integralNumbers(&v); changed {
				if b, err := json.Marshal(v); err == nil {
					raw = b
				}
			}
		}
		r.Body = io.NopCloser(bytes.NewReader(raw))
		r.ContentLength = int64(len(raw))
		next.ServeHTTP(w, r)
	})
}

func integralNumbers(v *any) bool {
	changed := false
	switch t := (*v).(type) {
	case map[string]any:
		for k, e := range t {
			if integralNumbers(&e) {
				t[k], changed = e, true
			}
		}
	case []any:
		for i := range t {
			if integralNumbers(&t[i]) {
				changed = true
			}
		}
	case json.Number:
		// Chỉ viết lại số trong khoảng số nguyên chính xác của float64. Không dùng số học độ chính xác tùy ý: số như
		// 1e6000000 làm treo CPU và cạn bộ nhớ (review M1, API-N1). Số ngoài khoảng giữ nguyên, bộ kiểm tra yêu cầu
		// báo lỗi theo lược đồ.
		s := string(t)
		if !strings.ContainsAny(s, ".eE") || len(s) > 32 {
			return false
		}
		f, err := strconv.ParseFloat(s, 64)
		if err != nil || f != math.Trunc(f) || math.Abs(f) > 1<<53 {
			return false
		}
		*v = json.Number(strconv.FormatInt(int64(f), 10))
		return true
	}
	return changed
}
