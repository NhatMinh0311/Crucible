# Kế hoạch: Giám sát và sao lưu

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `spec.md` |
| Trạng thái | Đã duyệt (16/12/2026) |

## 1. Chỉ số của runtime-api (pull request thứ nhất)

| Thành phần | Thiết kế |
|---|---|
| Gói `internal/metrics` | `Registry` riêng (kèm chỉ số tiến trình Go); histogram, counter, gauge ghi tại chỗ; `Collector` đọc `Snapshot` lúc lấy mẫu với thời hạn 5 giây; `Handler` phục vụ `GET /metrics` |
| Cổng | `METRICS_PORT` (mặc định 9464), máy chủ HTTP riêng, dừng cùng máy chủ API; compose không publish cổng này |
| Trạng thái | `session.Service.Snapshot`: một transaction chỉ đọc gồm đếm phiên (`store.CountActive`), độ trễ outbox (`store.OutboxLag`), trạng thái sức chứa (`capacityState`, `capacity.State.Usage`); `crucible_lab_up` từ `RefreshMemory` |
| Ghi tại chỗ | `provision` (sẵn sàng, theo `priority`), `Exec` (thời gian, `purpose`, `result`), `Consumer.deliver` (dead-letter), `terminal.ServeHTTP` (kết nối theo `mode`) |
| HTTP | `metrics.HTTP` bọc bộ định tuyến, middleware của strict handler ghi `operationId` vào context; `/healthz`, `/v1/terminal` không đo |
| Phụ thuộc | `github.com/prometheus/client_golang` v1.25.0 |

## 2. Hạ tầng giám sát và sao lưu (pull request thứ hai)

Prometheus, Grafana, Dozzle, `node-exporter` trên `cr-server`, dịch vụ `backup` trong `deploy/compose.yaml`; cấu hình và
dashboard trong `deploy/prometheus/`, `deploy/grafana/`; luật cảnh báo theo CR-DOC-04 mục 7.3. Ngân sách bộ nhớ của
`cr-server` được tính lại trước khi thêm dịch vụ (SC-003).

## 3. Kiểm thử

| Kiểm thử | Nội dung |
|---|---|
| `session.TestMetrics` | Ba phiên trên sức chứa hai chỗ: đếm theo pha, hàng đợi, bộ nhớ và số chỗ, `crucible_lab_up` lên rồi xuống, số lần ghi thời gian sẵn sàng; CSDL lỗi thì `crucible_metrics_snapshot_error` bằng 1 và không phát chuỗi trạng thái |
| `capacity.TestUsage` | Đặt trước chỉ tính phần chưa có phiên dùng, chỉ trong khung giữ chỗ |
| `httpapi.TestMetricsOperation` | Yêu cầu qua bộ định tuyến thật mang `operationId` |
| `metrics.TestHTTP`, `TestExecResult`, `TestHandler` | Nhãn `none`, không đo `/healthz`, phân loại kết quả lệnh, nội dung `/metrics` |
