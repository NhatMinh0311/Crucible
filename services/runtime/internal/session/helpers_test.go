package session_test

import (
	"context"
	"log/slog"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver/fake"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// small là chi phí một phiên small trong kiểm thử: 256 MiB + 64 MiB chi phí sandbox.
const small = 320 << 20

type clock struct{ offset atomic.Int64 }

func (c *clock) now() time.Time          { return time.Now().UTC().Add(time.Duration(c.offset.Load())) }
func (c *clock) advance(d time.Duration) { c.offset.Add(int64(d)) }

type harness struct {
	t     *testing.T
	store *store.Store
	drv   *fake.Driver
	svc   *session.Service
	clock *clock
}

// newHarness dựng Service với CSDL riêng trên máy chủ PostgreSQL pg, trình điều khiển giả và vòng chạy nền.
func newHarness(t *testing.T, pg string, memory int64) *harness {
	t.Helper()
	return newHarnessWith(t, pg, memory, nil)
}

func newHarnessWith(t *testing.T, pg string, memory int64, mutate func(*session.Options)) *harness {
	t.Helper()
	ctx := context.Background()
	st, err := store.Open(ctx, testenv.FreshDatabase(t, pg))
	if err != nil {
		t.Fatal(err)
	}
	drv := fake.New(memory)
	clk := &clock{}
	opts := session.Options{
		ProvisionTimeout: time.Minute, EventsSource: "/test", ImagePrefixes: []string{"img/"},
		Costs: capacity.Costs{Overhead: 64 << 20}, Now: clk.now,
	}
	if mutate != nil {
		mutate(&opts)
	}
	svc := session.New(st, drv, slog.Default(), opts)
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
		cancel()
		<-done
		svc.Wait()
		st.Close()
	})
	return &harness{t: t, store: st, drv: drv, svc: svc, clock: clk}
}

// newManualHarness dựng Service không chạy vòng Run: kiểm thử tự gọi Tick, RunQueue để điều khiển thứ tự xen kẽ.
func newManualHarness(t *testing.T, pg string, memory int64) *harness {
	t.Helper()
	ctx := context.Background()
	st, err := store.Open(ctx, testenv.FreshDatabase(t, pg))
	if err != nil {
		t.Fatal(err)
	}
	drv := fake.New(memory)
	clk := &clock{}
	svc := session.New(st, drv, slog.Default(), session.Options{
		ProvisionTimeout: time.Minute, EventsSource: "/test", ImagePrefixes: []string{"img/"},
		Costs: capacity.Costs{Overhead: 64 << 20}, Now: clk.now,
	})
	if err := svc.Reconcile(ctx); err != nil {
		t.Fatal(err)
	}
	svc.RefreshMemory(ctx)
	t.Cleanup(func() {
		svc.Wait()
		st.Close()
	})
	return &harness{t: t, store: st, drv: drv, svc: svc, clock: clk}
}

type req struct {
	priority    api.Priority
	quota       string
	reservation string
	profile     api.Profile
	network     api.RenderedEnvironmentNetwork
	ttl         int
	cpuHeavy    bool
}

func (h *harness) create(r req) (api.Session, error) {
	h.t.Helper()
	if r.priority == "" {
		r.priority = api.PRACTICE
	}
	if r.quota == "" {
		r.quota = "class:test"
	}
	if r.profile == "" {
		r.profile = api.Small
	}
	if r.network == "" {
		r.network = "none"
	}
	if r.ttl == 0 {
		r.ttl = 60
	}
	body := api.SessionCreate{
		OwnerUserId: uuid.New(), Priority: r.priority, QuotaAccountRef: r.quota,
		Environment: api.RenderedEnvironment{Image: "img/lab:1", Profile: r.profile, Network: r.network,
			TtlMinutes: r.ttl, IdleMinutes: 30, MaxExtensionMinutes: 30},
	}
	if r.reservation != "" {
		body.ReservationRef = &r.reservation
	}
	if r.cpuHeavy {
		body.Environment.CpuIntensive = &r.cpuHeavy
	}
	res, err := h.svc.Create(context.Background(), "test", uuid.New(), body)
	return res.Session, err
}

func (h *harness) mustCreate(r req) uuid.UUID {
	h.t.Helper()
	s, err := h.create(r)
	if err != nil {
		h.t.Fatalf("tạo phiên: %v", err)
	}
	return s.Id
}

// wait chờ phiên tới một trong các pha, tối đa 5 giây.
func (h *harness) wait(id uuid.UUID, phases ...string) *store.Session {
	h.t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for {
		s, err := store.GetSession(context.Background(), h.store.Pool, id)
		if err == nil {
			for _, p := range phases {
				if s.Phase == p {
					return s
				}
			}
		}
		if time.Now().After(deadline) {
			reason, detail := "", ""
			if s.EndReason != nil {
				reason = *s.EndReason
			}
			if s.FailureDetail != nil {
				detail = *s.FailureDetail
			}
			h.t.Fatalf("phiên %s không tới pha %v (đang %s, lý do %q, chi tiết %q)", id, phases, s.Phase, reason, detail)
		}
		time.Sleep(20 * time.Millisecond)
	}
}

// settle chạy vòng xếp hàng và chờ các phiên được cấp dựng xong.
func (h *harness) settle() {
	h.svc.RunQueue(context.Background())
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		var n int
		_ = h.store.Pool.QueryRow(context.Background(), `SELECT count(*) FROM sessions WHERE phase = 'PROVISIONING'`).Scan(&n)
		if n == 0 {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
	h.t.Fatal("còn phiên PROVISIONING")
}

func (h *harness) phase(id uuid.UUID) string {
	h.t.Helper()
	s, err := store.GetSession(context.Background(), h.store.Pool, id)
	if err != nil {
		h.t.Fatal(err)
	}
	return s.Phase
}
