// Package metrics định nghĩa chỉ số Prometheus của runtime-api (CR-DOC-04 mục 7.2, spec 011) và phục vụ chúng ở cổng
// riêng không đi qua Caddy (FR-001). Nhãn chỉ nhận tập giá trị hữu hạn, không có mã phiên hay mã người dùng (FR-004).
package metrics

import (
	"context"
	"net/http"
	"strconv"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	"github.com/prometheus/client_golang/prometheus/collectors"
	"github.com/prometheus/client_golang/prometheus/promhttp"
)

// Registry chứa mọi chỉ số của runtime-api, kể cả chỉ số của tiến trình Go.
var Registry = prometheus.NewRegistry()

var (
	// SessionReady: từ lúc phiên được cấp chỗ tới READY (Q1, Q2). Biên 5 giây trùng SLO.
	SessionReady = prometheus.NewHistogramVec(prometheus.HistogramOpts{
		Name: "crucible_session_ready_seconds", Help: "Thời gian từ lúc phiên được cấp chỗ tới READY.",
		Buckets: []float64{0.5, 1, 2, 3, 5, 8, 15, 30, 60, 120},
	}, []string{"priority"})
	// ProvisionFailed: phiên dựng môi trường lỗi hoặc quá hạn; cộng vào phần lỗi của SLO sẵn sàng (Q1).
	ProvisionFailed = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "crucible_session_provision_failed_total", Help: "Phiên dựng môi trường không thành công.",
	}, []string{"priority"})
	// SessionCPURatio: tỉ lệ CPU dùng so với giới hạn của mỗi khoảng lấy mẫu 15 giây, để chỉnh ngưỡng BR-M1.22.
	SessionCPURatio = prometheus.NewHistogramVec(prometheus.HistogramOpts{
		Name: "crucible_session_cpu_ratio", Help: "Tỉ lệ CPU dùng so với giới hạn của phiên, mỗi khoảng lấy mẫu.",
		Buckets: []float64{0.1, 0.25, 0.5, 0.75, 0.9, 1, 1.5},
	}, []string{"priority"})
	// ResourceViolations: lần phát hiện dùng CPU bất thường theo cách xử lý cuối cùng (AC-R5.1–AC-R5.3).
	ResourceViolations = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "crucible_resource_violations_total", Help: "Lần phát hiện dùng CPU bất thường theo cách xử lý.",
	}, []string{"priority", "action"})
	// OrphanResources: tài nguyên mồ côi lần đối soát gần nhất thấy (BR-M1.12, Q5); lớn hơn 0 lâu là xóa lỗi lặp lại.
	OrphanResources = prometheus.NewGaugeVec(prometheus.GaugeOpts{
		Name: "crucible_orphan_resources", Help: "Tài nguyên mồ côi lần đối soát gần nhất thấy.",
	}, []string{"kind"})
	// ExecDuration: thời gian lệnh chạy trong môi trường (AC-C2.3). Biên 3 giây trùng SLO của lệnh kiểm tra.
	ExecDuration = prometheus.NewHistogramVec(prometheus.HistogramOpts{
		Name: "crucible_exec_duration_seconds", Help: "Thời gian chạy lệnh trong môi trường.",
		Buckets: []float64{0.1, 0.25, 0.5, 1, 2, 3, 5, 10, 15, 30, 60},
	}, []string{"purpose", "result"})
	// TerminalConnections: kết nối terminal đang mở theo chế độ (Q3).
	TerminalConnections = prometheus.NewGaugeVec(prometheus.GaugeOpts{
		Name: "crucible_terminal_connections", Help: "Kết nối terminal đang mở.",
	}, []string{"mode"})
	// DeadLettered: sự kiện bị chuyển vào hàng đợi dead-letter (Q8).
	DeadLettered = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "crucible_events_dead_lettered_total", Help: "Sự kiện bị chuyển vào hàng đợi dead-letter.",
	}, []string{"queue"})
	// HTTPRequests, HTTPDuration: yêu cầu API theo operation của hợp đồng (SLO yêu cầu API thành công).
	HTTPRequests = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "crucible_http_requests_total", Help: "Yêu cầu API theo operation và mã trạng thái.",
	}, []string{"operation", "code"})
	HTTPDuration = prometheus.NewHistogramVec(prometheus.HistogramOpts{
		Name: "crucible_http_request_duration_seconds", Help: "Thời gian xử lý yêu cầu API theo operation.",
		Buckets: []float64{0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10},
	}, []string{"operation"})
)

func init() {
	Registry.MustRegister(collectors.NewGoCollector(), collectors.NewProcessCollector(collectors.ProcessCollectorOpts{}),
		SessionReady, ProvisionFailed, SessionCPURatio, ResourceViolations, OrphanResources, ExecDuration, TerminalConnections, DeadLettered, HTTPRequests, HTTPDuration)
	// Tạo sẵn chuỗi với giá trị 0: rate(), increase() trong luật cảnh báo không bỏ sót mẫu đầu tiên sau khởi động.
	for _, m := range []string{"INTERACTIVE", "VIEW"} {
		TerminalConnections.WithLabelValues(m)
	}
	for _, k := range []string{"container", "network"} {
		OrphanResources.WithLabelValues(k)
	}
	for _, p := range Priorities {
		SessionReady.WithLabelValues(p)
		ProvisionFailed.WithLabelValues(p)
	}
	for _, purpose := range []string{"CHECK", "RESTORE"} {
		for _, result := range []string{"ok", "failed", "timeout", "error"} {
			ExecDuration.WithLabelValues(purpose, result)
		}
	}
}

// ExecResult phân loại kết quả lệnh cho nhãn result: ok, failed (mã thoát khác 0), timeout, error (lỗi hệ thống).
func ExecResult(exitCode int, timedOut bool, err error) string {
	switch {
	case err != nil:
		return "error"
	case timedOut:
		return "timeout"
	case exitCode != 0:
		return "failed"
	default:
		return "ok"
	}
}

// Handler phục vụ /metrics theo định dạng Prometheus.
func Handler() http.Handler {
	mux := http.NewServeMux()
	mux.Handle("GET /metrics", promhttp.HandlerFor(Registry, promhttp.HandlerOpts{Timeout: 10 * time.Second}))
	return mux
}

type opKey struct{}

// HTTP đo yêu cầu API. Operation do SetOperation ghi từ middleware của strict handler; yêu cầu bị từ chối trước khi tới
// operation (xác thực, kiểm tra lược đồ, đường dẫn không có) mang operation "none". Terminal và /healthz không đo.
func HTTP(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/healthz" || r.URL.Path == "/v1/terminal" {
			next.ServeHTTP(w, r)
			return
		}
		op := new(string)
		*op = "none"
		rec := &statusWriter{ResponseWriter: w, code: http.StatusOK}
		start := time.Now()
		next.ServeHTTP(rec, r.WithContext(context.WithValue(r.Context(), opKey{}, op)))
		HTTPRequests.WithLabelValues(*op, strconv.Itoa(rec.code)).Inc()
		HTTPDuration.WithLabelValues(*op).Observe(time.Since(start).Seconds())
	})
}

// SetOperation ghi operationId của hợp đồng cho yêu cầu đang đo.
func SetOperation(ctx context.Context, operationID string) {
	if op, ok := ctx.Value(opKey{}).(*string); ok {
		*op = operationID
	}
}

type statusWriter struct {
	http.ResponseWriter
	code        int
	wroteHeader bool
}

func (w *statusWriter) WriteHeader(code int) {
	if !w.wroteHeader {
		w.code, w.wroteHeader = code, true
	}
	w.ResponseWriter.WriteHeader(code)
}

func (w *statusWriter) Write(p []byte) (int, error) {
	w.wroteHeader = true
	return w.ResponseWriter.Write(p)
}

// Unwrap cho http.ResponseController tìm Flusher của ResponseWriter gốc.
func (w *statusWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }
