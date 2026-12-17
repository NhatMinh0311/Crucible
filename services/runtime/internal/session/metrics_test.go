package session_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	"github.com/prometheus/client_golang/prometheus/testutil"
	dto "github.com/prometheus/client_model/go"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// gauge đọc giá trị của chỉ số name có đúng các nhãn labels; ok = false khi không có chuỗi đó.
func gauge(t *testing.T, reg *prometheus.Registry, name string, labels map[string]string) (float64, bool) {
	t.Helper()
	fams, err := reg.Gather()
	if err != nil {
		t.Fatal(err)
	}
	for _, f := range fams {
		if f.GetName() != name {
			continue
		}
	next:
		for _, m := range f.GetMetric() {
			got := map[string]string{}
			for _, l := range m.GetLabel() {
				got[l.GetName()] = l.GetValue()
			}
			if len(got) != len(labels) {
				continue
			}
			for k, v := range labels {
				if got[k] != v {
					continue next
				}
			}
			return m.GetGauge().GetValue(), true
		}
	}
	return 0, false
}

func readyCount(t *testing.T, priority string) uint64 {
	t.Helper()
	var m dto.Metric
	if err := metrics.SessionReady.WithLabelValues(priority).(prometheus.Histogram).Write(&m); err != nil {
		t.Fatal(err)
	}
	return m.GetHistogram().GetSampleCount()
}

func TestMetrics(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("spec 011 FR-002 FR-003 chỉ số phiên, hàng đợi, sức chứa, máy phiên", func(t *testing.T) {
		h := newHarness(t, pg, 2*small)
		reg := prometheus.NewRegistry()
		reg.MustRegister(&metrics.Collector{Source: h.svc, Service: "runtime-api"})
		before := readyCount(t, "PRACTICE")
		a, b := h.mustCreate(req{}), h.mustCreate(req{})
		h.mustCreate(req{})
		h.settle()
		h.wait(a, store.PhaseReady)
		h.wait(b, store.PhaseReady)

		want := []struct {
			name   string
			labels map[string]string
			value  float64
		}{
			{"crucible_sessions", map[string]string{"phase": "READY", "priority": "PRACTICE", "profile": "small"}, 2},
			{"crucible_sessions", map[string]string{"phase": "PENDING", "priority": "PRACTICE", "profile": "small"}, 1},
			{"crucible_session_queue_length", map[string]string{"priority": "PRACTICE"}, 1},
			{"crucible_session_queue_length", map[string]string{"priority": "EXAM"}, 0},
			{"crucible_capacity_bytes", map[string]string{"state": "total"}, 2 * small},
			{"crucible_capacity_bytes", map[string]string{"state": "used"}, 2 * small},
			{"crucible_capacity_bytes", map[string]string{"state": "reserved"}, 0},
			{"crucible_capacity_slots", map[string]string{"profile": "small", "state": "total"}, 2},
			{"crucible_capacity_slots", map[string]string{"profile": "small", "state": "free"}, 0},
			{"crucible_capacity_slots", map[string]string{"profile": "medium", "state": "total"}, 1},
			{"crucible_lab_up", map[string]string{}, 1},
			{"crucible_metrics_snapshot_error", map[string]string{}, 0},
		}
		for _, w := range want {
			if got, ok := gauge(t, reg, w.name, w.labels); !ok || got != w.value {
				t.Errorf("%s%v = %v (có: %v), mong đợi %v", w.name, w.labels, got, ok, w.value)
			}
		}
		// Chỉ các mức tài nguyên có trong bảng chi phí (review sau triển khai: "large" không tồn tại từng cho 44 chỗ).
		if _, ok := gauge(t, reg, "crucible_capacity_slots", map[string]string{"profile": "large", "state": "free"}); ok {
			t.Error("phát crucible_capacity_slots cho mức tài nguyên không có")
		}
		if lag, ok := gauge(t, reg, "crucible_outbox_lag_seconds", map[string]string{"service": "runtime-api"}); !ok || lag < 0 {
			t.Errorf("crucible_outbox_lag_seconds = %v (có: %v)", lag, ok)
		}
		if got := readyCount(t, "PRACTICE") - before; got != 2 {
			t.Errorf("crucible_session_ready_seconds ghi %d lần, mong đợi 2", got)
		}

		var em dto.Metric
		execCount := func() uint64 {
			_ = metrics.ExecDuration.WithLabelValues("CHECK", "ok").(prometheus.Histogram).Write(&em)
			return em.GetHistogram().GetSampleCount()
		}
		execBefore := execCount()
		if _, err := h.svc.Exec(ctx, a, api.ExecRequest{Purpose: api.CHECK, Script: "true", TimeoutSeconds: 5}); err != nil {
			t.Fatal(err)
		}
		if got := execCount() - execBefore; got != 1 {
			t.Errorf("crucible_exec_duration_seconds{purpose=CHECK,result=ok} ghi %d lần, mong đợi 1", got)
		}

		h.drv.SetMemory(0, errors.New("mất kết nối"))
		h.svc.RefreshMemory(ctx)
		if up, _ := gauge(t, reg, "crucible_lab_up", map[string]string{}); up != 0 {
			t.Errorf("máy phiên mất kết nối mà crucible_lab_up = %v", up)
		}
	})

	t.Run("spec 011 phiên dựng lỗi được đếm vào crucible_session_provision_failed_total", func(t *testing.T) {
		h := newHarnessWith(t, pg, 2*small, func(o *session.Options) { o.ProvisionTimeout = 100 * time.Millisecond })
		h.drv.SetProvisionDelay(time.Second)
		before := testutil.ToFloat64(metrics.ProvisionFailed.WithLabelValues("PRACTICE"))
		id := h.mustCreate(req{})
		h.settle()
		h.wait(id, store.PhaseFailed)
		if got := testutil.ToFloat64(metrics.ProvisionFailed.WithLabelValues("PRACTICE")) - before; got != 1 {
			t.Errorf("crucible_session_provision_failed_total tăng %v, mong đợi 1", got)
		}
	})

	t.Run("spec 011 đọc trạng thái lỗi thì không phát số liệu giả", func(t *testing.T) {
		h := newHarness(t, pg, 2*small)
		reg := prometheus.NewRegistry()
		reg.MustRegister(&metrics.Collector{Source: h.svc, Service: "runtime-api"})
		h.store.Pool.Close()
		if v, ok := gauge(t, reg, "crucible_metrics_snapshot_error", map[string]string{}); !ok || v != 1 {
			t.Errorf("crucible_metrics_snapshot_error = %v (có: %v)", v, ok)
		}
		if _, ok := gauge(t, reg, "crucible_lab_up", map[string]string{}); ok {
			t.Error("vẫn phát crucible_lab_up khi đọc trạng thái lỗi")
		}
	})
}
