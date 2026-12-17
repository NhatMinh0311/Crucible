// Package apitest kiểm thử tích hợp các operation hạn mức, đặt trước và sức chứa qua HTTP, với CSDL thật và trình điều
// khiển giả.
package apitest

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/auth"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver/fake"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/httpapi"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/quota"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/recording"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/reservation"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/settings"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// slot là chi phí một chỗ small trong kiểm thử: 256 MiB + 64 MiB chi phí sandbox, không có máy chủ gói.
const slot = 320 << 20

type clock struct{ offset atomic.Int64 }

func (c *clock) now() time.Time          { return time.Now().UTC().Add(time.Duration(c.offset.Load())) }
func (c *clock) advance(d time.Duration) { c.offset.Add(int64(d)) }

type caller struct{ sub, scopes, roles string }

var (
	learning = caller{sub: "service-account-learning", scopes: "runtime.reservations.write runtime.quota.write"}
	admin    = caller{sub: "11111111-1111-1111-1111-111111111111", roles: "ADMIN"}
	student  = caller{sub: "22222222-2222-2222-2222-222222222222"}
)

type harness struct {
	t     *testing.T
	srv   *httptest.Server
	store *store.Store
	drv   *fake.Driver
	svc   *session.Service
	clock *clock
	// reservations cho phép kiểm thử đổi cấu hình của bản cài đặt.
	reservations *reservation.Service
	// recorder, objects, signer: ghi phiên với kho đối tượng trong bộ nhớ (spec 009).
	recorder *recording.Recorder
	objects  *recording.Memory
	signer   *recording.Signer
	// settings: tham số hệ thống đọc CSDL (spec 012).
	settings *settings.Store
}

func testAuth(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		p := auth.NewPrincipal(r.Header.Get("X-Sub"), strings.Fields(r.Header.Get("X-Scopes")), strings.Fields(r.Header.Get("X-Roles")))
		next.ServeHTTP(w, r.WithContext(auth.WithPrincipal(r.Context(), p)))
	})
}

func newHarness(t *testing.T, pg string, memory int64) *harness {
	t.Helper()
	ctx := context.Background()
	st, err := store.Open(ctx, testenv.FreshDatabase(t, pg))
	if err != nil {
		t.Fatal(err)
	}
	drv := fake.New(memory)
	clk := &clock{}
	set := &settings.Store{Pool: st.Pool, Now: clk.now}
	svc := session.New(st, drv, slog.Default(), session.Options{
		ProvisionTimeout: time.Minute, EventsSource: "/test", ImagePrefixes: []string{"img/"},
		AllowedCapabilities: []string{"NET_ADMIN"}, Costs: capacity.Costs{Overhead: 64 << 20}, Now: clk.now, Settings: set,
	})
	quotas := &quota.Service{Store: st, Sessions: svc, Now: clk.now}
	reservations := &reservation.Service{Store: st, Sessions: svc, Driver: drv, ImagePrefixes: []string{"img/"},
		AllowedCapabilities: []string{"NET_ADMIN"}, Now: clk.now}
	objects := recording.NewMemory()
	recorder := &recording.Recorder{Objects: objects, Store: st, Events: events.Writer{Source: "/test"}, Log: slog.Default()}
	signer := &recording.Signer{Key: []byte("khoa-ky-duong-dan-ban-ghi-thu-nghiem-32")}
	handler, err := httpapi.NewHandler(&httpapi.Server{Sessions: svc, Quotas: quotas, Reservations: reservations,
		Recordings: recorder, Signer: signer, Settings: set},
		httpapi.Options{Authenticate: testAuth})
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewServer(handler)
	bg, cancel := context.WithCancel(ctx)
	done := make(chan struct{})
	go func() { _ = svc.Run(bg); close(done) }()
	// Chờ đối soát khởi động xong: kiểm thử gọi RunQueue trực tiếp, phiên được cấp trước đó bị đối soát chuyển FAILED.
	select {
	case <-svc.Ready():
	case <-done:
		t.Fatal("vòng Run dừng trước khi đối soát xong")
	}
	t.Cleanup(func() {
		srv.Close()
		cancel()
		<-done
		svc.Wait()
		set.Close()
		st.Close()
	})
	signer.BaseURL = srv.URL
	return &harness{t: t, srv: srv, store: st, drv: drv, svc: svc, clock: clk, reservations: reservations,
		recorder: recorder, objects: objects, signer: signer, settings: set}
}

func (h *harness) do(c caller, method, path string, body any, headers ...string) (int, map[string]any) {
	h.t.Helper()
	var rd io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	}
	req, _ := http.NewRequest(method, h.srv.URL+path, rd)
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-Sub", c.sub)
	req.Header.Set("X-Scopes", c.scopes)
	req.Header.Set("X-Roles", c.roles)
	for i := 0; i+1 < len(headers); i += 2 {
		req.Header.Set(headers[i], headers[i+1])
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		h.t.Fatal(err)
	}
	defer res.Body.Close()
	var out map[string]any
	_ = json.NewDecoder(res.Body).Decode(&out)
	return res.StatusCode, out
}

func num(m map[string]any, key string) float64 {
	v, _ := m[key].(float64)
	return v
}
