package metrics

import (
	"context"
	"log/slog"
	"time"

	"github.com/prometheus/client_golang/prometheus"
)

// Priorities, Profiles là tập giá trị nhãn được phát cả khi bằng 0, để luật cảnh báo không mất chuỗi khi chưa có phiên.
var (
	Priorities = []string{"EXAM", "PRACTICE", "LAB_CI"}
	Profiles   = []string{"small", "medium", "large"}
)

// SessionCount là số phiên chưa kết thúc theo pha, ưu tiên, mức tài nguyên.
type SessionCount struct {
	Phase, Priority, Profile string
	Count                    int
}

// Snapshot là trạng thái đọc lúc Prometheus lấy mẫu (FR-002).
type Snapshot struct {
	Sessions []SessionCount
	// Capacity: bộ nhớ dành cho phiên (total), đã cấp cho phiên đang chạy (used), giữ cho đặt trước chưa dùng (reserved).
	CapacityTotal, CapacityUsed, CapacityReserved int64
	// SlotCost là chi phí một phiên network none theo mức tài nguyên, để quy bộ nhớ ra số chỗ.
	SlotCost map[string]int64
	LabUp    bool
	// OutboxLag là tuổi của sự kiện chưa gửi lâu nhất trong outbox, giây.
	OutboxLag float64
}

// Source cung cấp Snapshot; session.Service hiện thực.
type Source interface {
	Snapshot(ctx context.Context) (Snapshot, error)
}

var (
	sessionsDesc  = prometheus.NewDesc("crucible_sessions", "Phiên chưa kết thúc theo pha.", []string{"phase", "priority", "profile"}, nil)
	queueDesc     = prometheus.NewDesc("crucible_session_queue_length", "Phiên đang chờ cấp.", []string{"priority"}, nil)
	bytesDesc     = prometheus.NewDesc("crucible_capacity_bytes", "Bộ nhớ của máy phiên dành cho phiên.", []string{"state"}, nil)
	slotsDesc     = prometheus.NewDesc("crucible_capacity_slots", "Số chỗ quy theo mức tài nguyên (network none).", []string{"profile", "state"}, nil)
	labDesc       = prometheus.NewDesc("crucible_lab_up", "Máy phiên trả lời Docker Engine ở lần kiểm tra gần nhất.", nil, nil)
	outboxDesc    = prometheus.NewDesc("crucible_outbox_lag_seconds", "Tuổi của sự kiện chưa gửi lâu nhất trong outbox.", []string{"service"}, nil)
	scrapeErrDesc = prometheus.NewDesc("crucible_metrics_snapshot_error", "1 khi lần đọc trạng thái cho chỉ số lỗi.", nil, nil)
)

// Collector phát chỉ số đọc từ Source mỗi lần Prometheus lấy mẫu.
type Collector struct {
	Source  Source
	Service string
	Log     *slog.Logger
}

func (c *Collector) Describe(ch chan<- *prometheus.Desc) {
	for _, d := range []*prometheus.Desc{sessionsDesc, queueDesc, bytesDesc, slotsDesc, labDesc, outboxDesc, scrapeErrDesc} {
		ch <- d
	}
}

func (c *Collector) Collect(ch chan<- prometheus.Metric) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	s, err := c.Source.Snapshot(ctx)
	if err != nil {
		// Không phát số liệu cũ hay số 0 giả: chuỗi vắng mặt và chỉ số lỗi bằng 1.
		if c.Log != nil {
			c.Log.Warn("đọc trạng thái cho chỉ số", "err", err)
		}
		ch <- prometheus.MustNewConstMetric(scrapeErrDesc, prometheus.GaugeValue, 1)
		return
	}
	ch <- prometheus.MustNewConstMetric(scrapeErrDesc, prometheus.GaugeValue, 0)
	queue := map[string]int{}
	for _, p := range Priorities {
		queue[p] = 0
	}
	for _, sc := range s.Sessions {
		ch <- prometheus.MustNewConstMetric(sessionsDesc, prometheus.GaugeValue, float64(sc.Count), sc.Phase, sc.Priority, sc.Profile)
		if sc.Phase == "PENDING" {
			queue[sc.Priority] += sc.Count
		}
	}
	for p, n := range queue {
		ch <- prometheus.MustNewConstMetric(queueDesc, prometheus.GaugeValue, float64(n), p)
	}
	for state, v := range map[string]int64{"total": s.CapacityTotal, "used": s.CapacityUsed, "reserved": s.CapacityReserved} {
		ch <- prometheus.MustNewConstMetric(bytesDesc, prometheus.GaugeValue, float64(v), state)
	}
	free := max(0, s.CapacityTotal-s.CapacityUsed-s.CapacityReserved)
	for _, p := range Profiles {
		cost := s.SlotCost[p]
		if cost <= 0 {
			continue
		}
		ch <- prometheus.MustNewConstMetric(slotsDesc, prometheus.GaugeValue, float64(s.CapacityTotal/cost), p, "total")
		ch <- prometheus.MustNewConstMetric(slotsDesc, prometheus.GaugeValue, float64(free/cost), p, "free")
	}
	up := 0.0
	if s.LabUp {
		up = 1
	}
	ch <- prometheus.MustNewConstMetric(labDesc, prometheus.GaugeValue, up)
	ch <- prometheus.MustNewConstMetric(outboxDesc, prometheus.GaugeValue, s.OutboxLag, c.Service)
}
