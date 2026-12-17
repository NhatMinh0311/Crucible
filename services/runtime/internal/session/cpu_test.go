package session_test

import (
	"context"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/prometheus/client_golang/prometheus/testutil"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// frames ghi lại khung gửi tới terminal của từng phiên.
type frames struct {
	mu  sync.Mutex
	got map[uuid.UUID][]map[string]any
}

func (f *frames) Notify(id uuid.UUID, frame any) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.got == nil {
		f.got = map[uuid.UUID][]map[string]any{}
	}
	if m, ok := frame.(map[string]any); ok {
		f.got[id] = append(f.got[id], m)
	}
}
func (f *frames) CloseSession(uuid.UUID, string) {}

// count đếm khung có type, code cho phiên.
func (f *frames) count(id uuid.UUID, typ, code string) int {
	f.mu.Lock()
	defer f.mu.Unlock()
	n := 0
	for _, m := range f.got[id] {
		if m["type"] == typ && m["code"] == code {
			n++
		}
	}
	return n
}

// cpuRun mô phỏng phiên small (1 CPU) dùng CPU ở tỉ lệ ratio của giới hạn trong d, lấy mẫu mỗi 15 giây.
func cpuRun(h *harness, handle string, ratio float64, d time.Duration) {
	cpuRunN(h, handle, 1, ratio, d)
}

// cpuRunN như cpuRun với phiên có cpus CPU.
func cpuRunN(h *harness, handle string, cpus int, ratio float64, d time.Duration) {
	for step := time.Duration(0); step < d; step += 15 * time.Second {
		h.clock.advance(15 * time.Second)
		h.drv.AddCPU(handle, uint64(ratio*15e9*float64(cpus)))
		h.svc.SampleResources(context.Background())
	}
}

func violations(t *testing.T, h *harness, id uuid.UUID) []string {
	t.Helper()
	rows, err := h.store.Pool.Query(context.Background(), `SELECT action FROM resource_violations WHERE session_id = $1 ORDER BY detected_at`, id)
	if err != nil {
		t.Fatal(err)
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var a string
		_ = rows.Scan(&a)
		out = append(out, a)
	}
	return out
}

func alerts(t *testing.T, h *harness, id uuid.UUID) int {
	t.Helper()
	var n int
	_ = h.store.Pool.QueryRow(context.Background(), `SELECT count(*) FROM crucible_outbox WHERE type = 'runtime.session.resource-alert'
		AND payload->'data'->>'sessionId' = $1`, id.String()).Scan(&n)
	return n
}

func TestCPUAbuse(t *testing.T) {
	pg := testenv.Postgres(t)
	start := func(t *testing.T, r req) (*harness, *frames, uuid.UUID, string) {
		h := newManualHarness(t, pg, 4*small)
		f := &frames{}
		h.svc.SetNotifier(f)
		id := h.mustCreate(r)
		h.svc.RunQueue(context.Background())
		sess := h.wait(id, store.PhaseReady)
		h.svc.SampleResources(context.Background()) // mẫu đầu tiên
		return h, f, id, *sess.ContainerID
	}

	t.Run("AC-R5.1 BR-M1.23 phiên luyện tập vượt ngưỡng 10 phút bị cảnh báo, 5 phút nữa vẫn vượt thì RESOURCE_ABUSE", func(t *testing.T) {
		h, f, id, handle := start(t, req{})
		cpuRun(h, handle, 0.95, 9*time.Minute+45*time.Second)
		if f.count(id, "warning", "CPU_ABUSE") != 0 {
			t.Fatal("cảnh báo trước khi đủ 10 phút dữ liệu")
		}
		cpuRun(h, handle, 0.95, 15*time.Second)
		if f.count(id, "warning", "CPU_ABUSE") != 1 || len(violations(t, h, id)) != 1 || alerts(t, h, id) != 1 {
			t.Fatalf("sau 10 phút: khung %d, lần phát hiện %v, sự kiện %d", f.count(id, "warning", "CPU_ABUSE"),
				violations(t, h, id), alerts(t, h, id))
		}
		cpuRun(h, handle, 0.95, 5*time.Minute)
		got := h.wait(id, store.PhaseTerminated)
		if got.EndReason == nil || *got.EndReason != string(api.EndReasonRESOURCEABUSE) {
			t.Errorf("lý do kết thúc %v", got.EndReason)
		}
		if v := violations(t, h, id); len(v) != 1 || v[0] != "TERMINATED" {
			t.Errorf("cách xử lý cuối cùng %v, mong đợi [TERMINATED]", v)
		}
	})

	t.Run("BR-M1.23 FR-007 FR-008 giảm trong thời gian chờ thì gỡ cảnh báo, xét lại sau một cửa sổ mới", func(t *testing.T) {
		h, f, id, handle := start(t, req{})
		cpuRun(h, handle, 0.95, 10*time.Minute)
		cpuRun(h, handle, 0.1, 5*time.Minute)
		if f.count(id, "warning-cleared", "CPU_ABUSE") != 1 || h.phase(id) != store.PhaseReady {
			t.Fatalf("gỡ cảnh báo: khung %d, pha %s", f.count(id, "warning-cleared", "CPU_ABUSE"), h.phase(id))
		}
		if v := violations(t, h, id); len(v) != 1 || v[0] != "WARNED" {
			t.Errorf("cách xử lý cuối cùng %v, mong đợi [WARNED]", v)
		}
		cpuRun(h, handle, 0.95, 9*time.Minute+45*time.Second)
		if f.count(id, "warning", "CPU_ABUSE") != 1 {
			t.Error("cảnh báo lại trước khi đủ một cửa sổ mới tính từ lúc gỡ")
		}
		cpuRun(h, handle, 0.95, 15*time.Second)
		if f.count(id, "warning", "CPU_ABUSE") != 2 {
			t.Error("đủ một cửa sổ mới mà chưa cảnh báo lại")
		}
	})

	t.Run("AC-R5.2 BR-M1.24 phiên thi chỉ báo REPORTED, tối đa một lần mỗi 10 phút", func(t *testing.T) {
		h, f, id, handle := start(t, req{priority: api.EXAM, quota: "exam:x"})
		reported := testutil.ToFloat64(metrics.ResourceViolations.WithLabelValues("EXAM", "REPORTED"))
		cpuRun(h, handle, 0.95, 25*time.Minute)
		if got := testutil.ToFloat64(metrics.ResourceViolations.WithLabelValues("EXAM", "REPORTED")) - reported; got != 2 {
			t.Errorf("crucible_resource_violations_total{EXAM,REPORTED} tăng %v, mong đợi 2", got)
		}
		if v := violations(t, h, id); len(v) != 2 || v[0] != "REPORTED" || v[1] != "REPORTED" {
			t.Errorf("lần phát hiện %v, mong đợi 2 lần REPORTED (phút 10, 20)", v)
		}
		if alerts(t, h, id) != 2 || f.count(id, "warning", "CPU_ABUSE") != 0 || h.phase(id) != store.PhaseReady {
			t.Errorf("sự kiện %d, khung %d, pha %s", alerts(t, h, id), f.count(id, "warning", "CPU_ABUSE"), h.phase(id))
		}
	})

	t.Run("BR-M1.22 tỉ lệ tính theo số CPU của mức tài nguyên (medium: 2 CPU)", func(t *testing.T) {
		h, f, id, handle := start(t, req{profile: api.Medium})
		cpuRunN(h, handle, 2, 0.6, 15*time.Minute) // 1,2 CPU trên 2: 60%, dưới ngưỡng
		if f.count(id, "warning", "CPU_ABUSE") != 0 {
			t.Error("phiên medium dùng 60% giới hạn bị cảnh báo")
		}
		cpuRunN(h, handle, 2, 0.95, 10*time.Minute)
		if f.count(id, "warning", "CPU_ABUSE") != 1 {
			t.Error("phiên medium dùng 95% giới hạn không bị cảnh báo")
		}
	})

	t.Run("BR-M1.23 tới terminateAt chỉ xét trung bình cpuAbuse.graceMinutes, không phải cả cửa sổ", func(t *testing.T) {
		h, f, id, handle := start(t, req{})
		cpuRun(h, handle, 1.0, 10*time.Minute)
		// Thời gian chờ 5 phút ở 0,85: trung bình 5 phút (0,85) dưới ngưỡng 0,9, trung bình 10 phút (1,0 và 0,85: 0,925)
		// vẫn vượt; tính nhầm theo cả cửa sổ thì phiên bị kết thúc.
		cpuRun(h, handle, 0.85, 5*time.Minute)
		if f.count(id, "warning-cleared", "CPU_ABUSE") != 1 || h.phase(id) != store.PhaseReady {
			t.Errorf("trung bình thời gian chờ dưới ngưỡng mà không gỡ cảnh báo: pha %s", h.phase(id))
		}
	})

	t.Run("AC-R5.4 bài lab cpuIntensive và phiên LAB_CI không bị giám sát", func(t *testing.T) {
		for _, r := range []req{{cpuHeavy: true}, {priority: api.LABCI}} {
			h, _, id, handle := start(t, r)
			cpuRun(h, handle, 1.0, 20*time.Minute)
			if v := violations(t, h, id); len(v) != 0 || h.phase(id) != store.PhaseReady {
				t.Errorf("%+v: lần phát hiện %v, pha %s", r, v, h.phase(id))
			}
		}
	})

	t.Run("FR-007 học viên thao tác lại sau cảnh báo IDLE thì gỡ cảnh báo", func(t *testing.T) {
		h, f, id, _ := start(t, req{})
		h.clock.advance(28*time.Minute + 30*time.Second) // không hoạt động 30 phút, cảnh báo trước 2 phút
		h.svc.Tick(context.Background())
		if f.count(id, "warning", "IDLE") != 1 {
			t.Fatal("chưa cảnh báo IDLE")
		}
		h.clock.advance(5 * time.Second)
		h.svc.Tick(context.Background())
		if f.count(id, "warning-cleared", "IDLE") != 0 {
			t.Fatal("gỡ cảnh báo IDLE khi học viên chưa thao tác")
		}
		h.clock.advance(5 * time.Second)
		h.svc.Touch(id)
		h.svc.Tick(context.Background())
		if f.count(id, "warning-cleared", "IDLE") != 1 {
			t.Error("thao tác lại mà không gỡ cảnh báo IDLE")
		}
		h.svc.Tick(context.Background())
		if f.count(id, "warning-cleared", "IDLE") != 1 {
			t.Error("gửi khung gỡ cảnh báo nhiều lần")
		}
	})
}
