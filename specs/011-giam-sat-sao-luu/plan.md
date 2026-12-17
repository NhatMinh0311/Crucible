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

| Thành phần | Thiết kế |
|---|---|
| Prometheus v3.17.0 | `deploy/prometheus/prometheus.yml`: `runtime-api:9464`, `/actuator/prometheus` của M2, M3, node-exporter của hai máy ảo; giữ 7 ngày; luật `alerts.yml` có kiểm thử `alerts_test.yml` chạy bằng `promtool test rules` trong CI |
| node-exporter v1.13.1 | Container `network_mode: host`, `pid: host`, nghe trên gateway Docker (`DOCKER_GATEWAY_IP`, mặc định `172.17.0.1`) để chỉ container trên máy đọc được; Prometheus gọi qua `host.docker.internal` (`host-gateway`); textfile collector đọc `./backup-metrics` |
| Grafana 13.3.3 | Đường dẫn con `/grafana/`, tài khoản `admin` (`GRAFANA_ADMIN_PASSWORD`), nguồn dữ liệu và ba dashboard nạp từ `deploy/grafana/`, không sửa được trên giao diện |
| Dozzle v11.6.3 | `/dozzle/`, `DOZZLE_AUTH_PROVIDER=simple`, `deploy.sh` sinh `secrets/dozzle/users.yml` (bcrypt) từ `DOZZLE_PASSWORD`; thao tác trên container để mặc định tắt |
| `backup` | Image `images/crucible-backup` (PostgreSQL 18.6 alpine, `mcli`): `pg_dump -Fc` mỗi giờ, `hourly/` giữ 48, `daily/` giữ 14, ghi `crucible_backup_last_success_timestamp` dạng textfile |
| SLO sẵn sàng | Phần lỗi gồm phiên sẵn sàng quá 5 giây và `crucible_session_provision_failed_total` |

## 3. Kiểm thử

| Kiểm thử | Nội dung |
|---|---|
| `session.TestMetrics` | Ba phiên trên sức chứa hai chỗ: đếm theo pha, hàng đợi, bộ nhớ và số chỗ, `crucible_lab_up` lên rồi xuống, số lần ghi thời gian sẵn sàng; CSDL lỗi thì `crucible_metrics_snapshot_error` bằng 1 và không phát chuỗi trạng thái |
| `capacity.TestUsage` | Đặt trước chỉ tính phần chưa có phiên dùng, chỉ trong khung giữ chỗ |
| `httpapi.TestMetricsOperation` | Yêu cầu qua bộ định tuyến thật mang `operationId` |
| `metrics.TestHTTP`, `TestExecResult`, `TestHandler` | Nhãn `none`, không đo `/healthz`, phân loại kết quả lệnh, nội dung `/metrics` |
