package apitest

import (
	"context"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Kiểm thử hồi quy cho các lỗi tìm thấy khi review toàn bộ M1 ngày 16/12/2026.
func TestSecurityRegressions(t *testing.T) {
	pg := testenv.Postgres(t)
	h := newHarness(t, pg, 0)

	t.Run("API-N1 số có số mũ rất lớn bị từ chối nhanh", func(t *testing.T) {
		for _, body := range []string{`{"minutes":1e6000000}`, `{"minutes":1e600000000}`} {
			req, _ := http.NewRequest(http.MethodPost, h.srv.URL+"/v1/sessions/00000000-0000-4000-8000-000000000001/extend",
				strings.NewReader(body))
			req.Header.Set("Content-Type", "application/json")
			req.Header.Set("X-Sub", student.sub)
			start := time.Now()
			res, err := http.DefaultClient.Do(req)
			if err != nil {
				t.Fatal(err)
			}
			_ = res.Body.Close()
			if d := time.Since(start); d > 2*time.Second || res.StatusCode != http.StatusBadRequest {
				t.Errorf("%s: mã %d sau %v, mong đợi 400 trong 2 giây", body, res.StatusCode, d)
			}
		}
	})

	t.Run("API-N2 BR-M1.21 dịch vụ không ghi đè được tài khoản gốc đã có", func(t *testing.T) {
		if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:goc", map[string]any{
			"weeklyMinutes": 600, "maxConcurrentSessions": 10, "monthlyReservationSlotHours": 100}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		for _, ref := range []string{"instructor:goc", "system:lab-ci"} {
			if ref == "system:lab-ci" {
				if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/"+ref, map[string]any{
					"weeklyMinutes": 1000, "maxConcurrentSessions": 20}); code != http.StatusOK {
					t.Fatal(code, b)
				}
			}
			code, b := h.do(learning, http.MethodPut, "/v1/quota-accounts/"+ref, map[string]any{
				"parentRef": "instructor:khac", "weeklyMinutes": 5000, "maxConcurrentSessions": 500})
			if code != http.StatusForbidden || b["code"] != "FORBIDDEN" {
				t.Errorf("%s: mong đợi 403 FORBIDDEN, nhận %d %v", ref, code, b)
			}
			_, acc := h.do(admin, http.MethodGet, "/v1/quota-accounts/"+ref, nil)
			if acc["parentRef"] != nil {
				t.Errorf("%s bị đổi thành tài khoản con: %v", ref, acc)
			}
		}
		_, acc := h.do(admin, http.MethodGet, "/v1/quota-accounts/instructor:goc", nil)
		if num(acc, "monthlyReservationSlotHours") != 100 {
			t.Errorf("mất ngân sách đặt trước: %v", acc)
		}
	})

	t.Run("BR-M1.21 M3 nhận tài khoản lớp do M1 tự tạo làm tài khoản con", func(t *testing.T) {
		h := newHarness(t, pg, 1000*slot) // cần sức chứa cho đặt trước
		// Quyết định 16/12/2026: phiên dùng class:X trước khi M3 tạo lớp làm M1 tự tạo class:X là tài khoản gốc (spec 006
		// FR-009); M3 chuyển được nó thành tài khoản con. Tài khoản tự tạo không phải class:, tài khoản lớp đã có đặt
		// trước còn mở và tài khoản gốc do ADMIN đặt thì không.
		createSession(h, "class:tu-tao")
		createSession(h, "instructor:tu-tao")
		if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:cua-lop", map[string]any{
			"weeklyMinutes": 600, "maxConcurrentSessions": 10, "monthlyReservationSlotHours": 100}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		claim := func(ref string) (int, map[string]any) {
			return h.do(learning, http.MethodPut, "/v1/quota-accounts/"+ref, map[string]any{
				"parentRef": "instructor:cua-lop", "weeklyMinutes": 30, "maxConcurrentSessions": 5})
		}
		if code, b := claim("class:tu-tao"); code != http.StatusOK || b["parentRef"] != "instructor:cua-lop" {
			t.Fatalf("class: tự tạo: mong đợi 200 và tài khoản thành con, nhận %d %v", code, b)
		}
		// Sau khi được ghi rõ, tài khoản không còn là tài khoản tự tạo.
		var auto bool
		_ = h.store.Pool.QueryRow(context.Background(), `SELECT auto_created FROM quota_accounts WHERE ref = 'class:tu-tao'`).Scan(&auto)
		if auto {
			t.Error("tài khoản vẫn đánh dấu tự tạo sau khi M3 ghi")
		}
		if code, b := claim("instructor:tu-tao"); code != http.StatusForbidden {
			t.Errorf("instructor: tự tạo: mong đợi 403, nhận %d %v", code, b)
		}
		if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/class:admin-dat", map[string]any{
			"weeklyMinutes": 60, "maxConcurrentSessions": 5}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		if code, b := claim("class:admin-dat"); code != http.StatusForbidden {
			t.Errorf("class: gốc do ADMIN đặt: mong đợi 403, nhận %d %v", code, b)
		}
		if code, b := h.reserve(reservationBody("exam:tu-tao", "class:co-dat-truoc", 1, nextMonth(h.clock.now()), time.Hour)); code != http.StatusCreated {
			t.Fatal(code, b)
		}
		if code, b := claim("class:co-dat-truoc"); code != http.StatusForbidden {
			t.Errorf("class: tự tạo có đặt trước còn mở: mong đợi 403, nhận %d %v", code, b)
		}
	})

	t.Run("BR-M1.18 tạo phiên và đặt trước đồng thời trên tài khoản lớp không deadlock", func(t *testing.T) {
		h := newHarness(t, pg, 1000*slot) // cần sức chứa cho đặt trước
		// Review PR #72: checkQuota khóa lớp rồi tài khoản gốc; tạo đặt trước từng khóa tài khoản gốc trước rồi lấy
		// FOR KEY SHARE trên dòng lớp khi ghi đặt trước, hai giao dịch chờ nhau (40P01, trả 500).
		if code, b := h.do(admin, http.MethodPut, "/v1/quota-accounts/instructor:dong-thoi", map[string]any{
			"weeklyMinutes": 100000, "maxConcurrentSessions": 500, "monthlyReservationSlotHours": 100000}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		if code, b := h.do(learning, http.MethodPut, "/v1/quota-accounts/class:dong-thoi", map[string]any{
			"parentRef": "instructor:dong-thoi", "weeklyMinutes": 100000, "maxConcurrentSessions": 500}); code != http.StatusOK {
			t.Fatal(code, b)
		}
		svc := caller{sub: "service-account-content", scopes: "runtime.sessions.write runtime.sessions.read"}
		start := nextMonth(h.clock.now())
		var wg sync.WaitGroup
		var failed atomic.Int32
		for i := range 40 {
			wg.Go(func() {
				var code int
				var b map[string]any
				if i%2 == 0 {
					code, b = h.reserve(reservationBody(fmt.Sprintf("exam:dt-%d", i), "class:dong-thoi", 1,
						start.Add(time.Duration(i)*time.Hour), time.Hour))
				} else {
					code, b = h.do(svc, http.MethodPost, "/v1/sessions", map[string]any{"ownerUserId": uuid.NewString(),
						"priority": "PRACTICE", "quotaAccountRef": "class:dong-thoi", "environment": map[string]any{
							"image": "img/lab:1", "profile": "small", "ttlMinutes": 60, "idleMinutes": 15,
							"maxExtensionMinutes": 0, "network": "none"}}, "Idempotency-Key", newKey())
				}
				if code >= 500 {
					failed.Add(1)
					t.Errorf("yêu cầu %d: %d %v", i, code, b)
				}
			})
		}
		wg.Wait()
		if failed.Load() > 0 {
			t.Fatalf("%d yêu cầu lỗi 5xx", failed.Load())
		}
	})
}

// runtime-api 1.2.3: lý do kết thúc ADMIN chỉ dành cho vai trò ADMIN; tài khoản dịch vụ nhận 403 (review M1, P2).
func TestTerminateAdminReason(t *testing.T) {
	h := newHarness(t, testenv.Postgres(t), 10*slot)
	svc := caller{sub: "service-account-content", scopes: "runtime.sessions.write runtime.sessions.read"}
	id := createSession(h, "class:ly-do")["id"].(string)
	if code, b := h.do(svc, http.MethodPost, "/v1/sessions/"+id+"/terminate", map[string]any{"reason": "ADMIN"}); code != http.StatusForbidden {
		t.Errorf("dịch vụ dùng lý do ADMIN: %d %v", code, b)
	}
	if code, b := h.do(svc, http.MethodPost, "/v1/sessions/"+id+"/terminate", map[string]any{"reason": "CANCELLED"}); code != http.StatusOK {
		t.Errorf("dịch vụ dùng lý do CANCELLED: %d %v", code, b)
	}
	id2 := createSession(h, "class:ly-do")["id"].(string)
	if code, b := h.do(admin, http.MethodPost, "/v1/sessions/"+id2+"/terminate", map[string]any{"reason": "ADMIN"}); code != http.StatusOK || b["endReason"] != "ADMIN" {
		t.Errorf("ADMIN dùng lý do ADMIN: %d %v", code, b)
	}
}
