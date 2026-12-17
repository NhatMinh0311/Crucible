package session_test

import (
	"context"
	"errors"
	"log/slog"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver/fake"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

type hookDriver struct {
	*fake.Driver
	afterList  func()
	destroyErr error
}

func (d *hookDriver) List(ctx context.Context) ([]driver.Instance, error) {
	out, err := d.Driver.List(ctx)
	if d.afterList != nil {
		d.afterList()
	}
	return out, err
}

func (d *hookDriver) Destroy(ctx context.Context, h string) error {
	if d.destroyErr != nil {
		return d.destroyErr
	}
	return d.Driver.Destroy(ctx, h)
}

func newHookHarness(t *testing.T, st *store.Store, memory int64) (*hookDriver, *session.Service, *clock) {
	drv := &hookDriver{Driver: fake.New(memory)}
	clk := &clock{}
	svc := session.New(st, drv, slog.Default(), session.Options{
		ProvisionTimeout: time.Minute, EventsSource: "/test", ImagePrefixes: []string{"img/"},
		Costs: capacity.Costs{Overhead: 64 << 20}, Now: clk.now,
	})
	if err := svc.Reconcile(context.Background()); err != nil {
		t.Fatal(err)
	}
	svc.RefreshMemory(context.Background())
	t.Cleanup(svc.Wait)
	return drv, svc, clk
}

func TestLabReconcileReadyRace(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()
	st, err := store.Open(ctx, testenv.FreshDatabase(t, pg))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(st.Close)
	drv, svc, clk := newHookHarness(t, st, 4*small)
	h := &harness{t: t, store: st, drv: drv.Driver, svc: svc, clock: clk}
	drv.SetProvisionDelay(300 * time.Millisecond)
	id := h.mustCreate(req{})
	svc.RunQueue(ctx)
	h.wait(id, store.PhaseProvisioning)
	// Liệt kê xong khi phiên còn đang dựng; phiên READY trước khi đối soát đọc CSDL.
	drv.afterList = func() { h.wait(id, store.PhaseReady) }
	svc.ReconcileOrphans(ctx)
	drv.afterList = nil
	got := h.wait(id, store.PhaseReady, store.PhaseTerminated)
	if got.Phase != store.PhaseReady {
		t.Errorf("phiên vừa READY bị đối soát kết thúc: %s %v", got.Phase, *got.EndReason)
	}
}

func TestLabRestartWhileLost(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()
	st, err := store.Open(ctx, testenv.FreshDatabase(t, pg))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(st.Close)
	drv, svc, clk := newHookHarness(t, st, 4*small)
	h := &harness{t: t, store: st, drv: drv.Driver, svc: svc, clock: clk}
	id := h.mustCreate(req{})
	svc.RunQueue(ctx)
	h.wait(id, store.PhaseReady)
	drv.SetMemory(0, errors.New("down"))
	clk.advance(50 * time.Second)
	svc.RefreshMemory(ctx)
	if h.phase(id) != store.PhaseLost {
		t.Fatal("không LOST")
	}
	// runtime-api khởi động lại khi máy phiên đã trở lại.
	drv.SetMemory(4*small, nil)
	svc2 := session.New(st, drv, slog.Default(), session.Options{
		ProvisionTimeout: time.Minute, EventsSource: "/test", ImagePrefixes: []string{"img/"},
		Costs: capacity.Costs{Overhead: 64 << 20}, Now: clk.now,
	})
	if err := svc2.Reconcile(ctx); err != nil {
		t.Fatal(err)
	}
	svc2.RefreshMemory(ctx)
	svc2.Wait()
	svc2.RefreshMemory(ctx)
	svc2.Wait()
	time.Sleep(200 * time.Millisecond)
	if p := h.phase(id); p != store.PhaseTerminated {
		t.Errorf("sau khởi động lại phiên LOST kẹt ở %s, môi trường còn %d", p, drv.Running())
	}
}
