# Đặc tả: Giám sát và sao lưu

| Thuộc tính | Giá trị |
|---|---|
| Mã | 011-giam-sat-sao-luu |
| Module | M1 `runtime-api` (metric), hạ tầng nền tảng (giám sát, sao lưu) |
| Mốc | MB (#17) |
| Trạng thái | Đã duyệt (16/12/2026, trưởng nhóm giao tự quyết thiết kế các issue MB) |
| Ngày lập | 16/12/2026 |
| Issue | #17 |
| Tài liệu liên quan | CR-DOC-04 mục 7, 8; CR-DOC-01 Q1–Q11; ADR-0012; CR-MOD-M1 mục 10 |
| Yêu cầu ban đầu | #17 "Giám sát và sao lưu: Prometheus, Grafana, Dozzle, dashboard phiên và sức chứa, pg_dump mỗi giờ" |

## 1. Mục tiêu

Quan sát được hệ thống trên môi trường chuẩn (phiên, sức chứa, hàng đợi, độ trễ, outbox, máy ảo) qua Prometheus và
Grafana, nhận cảnh báo theo CR-DOC-04 mục 7.3, xem log bằng Dozzle, và sao lưu PostgreSQL mỗi giờ để đạt RPO ≤ 1 giờ
(Q11).

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Endpoint `/metrics` của `runtime-api` với các chỉ số M1 đã có dữ liệu (mục 3) và chỉ số HTTP theo operation | Chỉ số của tính năng chưa hiện thực: `crucible_prepull_pending`, `crucible_orphan_resources` (#23), `crucible_session_cpu_ratio`, `crucible_resource_violations_total` (#22), `crucible_terminal_rtt_seconds` |
| Prometheus, Grafana (nguồn dữ liệu, dashboard dạng mã), Dozzle, `node-exporter` trên `cr-server` (`cr-lab` đã có từ cloud-init), luật cảnh báo | Endpoint Prometheus của M2, M3 (`micrometer-registry-prometheus`): báo chủ module; Prometheus đã cấu hình sẵn đích |
| Dịch vụ `backup`: `pg_dump -Fc` mỗi giờ cho từng CSDL lên SeaweedFS (bucket `backups`), giữ 48 bản theo giờ và 14 bản theo ngày, chỉ số lần thành công gần nhất | Chép bản sao lưu ra máy vật lý (thao tác của người vận hành, CR-DOC-04 mục 8); gửi cảnh báo ra kênh chat (cần webhook của nhóm) |

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | `GET /metrics` của `runtime-api` theo định dạng Prometheus, không xác thực, chỉ phục vụ trong mạng nội bộ (Caddy không định tuyến tới) |
| FR-002 | Chỉ số tính lúc Prometheus đọc từ CSDL và trạng thái trong bộ nhớ: `crucible_sessions{phase,priority,profile}`, `crucible_session_queue_length{priority}`, `crucible_capacity_bytes{state}`, `crucible_capacity_slots{profile,state}`, `crucible_lab_up`, `crucible_outbox_lag_seconds{service}`, `crucible_terminal_connections{mode}`; đọc lỗi thì không phát số liệu giả, `crucible_metrics_snapshot_error` bằng 1 |
| FR-003 | Chỉ số ghi tại chỗ xảy ra: `crucible_session_ready_seconds{priority}` (cấp chỗ tới khi dựng xong môi trường, bucket có biên 5 giây), `crucible_session_provision_failed_total{priority}`, `crucible_exec_duration_seconds{purpose,result}` (bucket có biên 3 giây), `crucible_events_dead_lettered_total{queue}`, `crucible_http_requests_total{operation,code}`, `crucible_http_request_duration_seconds{operation}` |
| FR-004 | Nhãn chỉ nhận tập giá trị hữu hạn (không mã phiên, mã người dùng) |
| FR-005 | Prometheus đọc `runtime-api`, M2, M3, `node-exporter` của hai máy ảo, `backup`; giữ dữ liệu 7 ngày; luật cảnh báo theo CR-DOC-04 mục 7.3 với các chỉ số đã có |
| FR-006 | Grafana dùng nguồn dữ liệu Prometheus và dashboard lưu trong kho (`deploy/grafana/`): "Phiên và sức chứa", "Dịch vụ", "Máy ảo"; truy cập qua Caddy tại `/grafana/`, đăng nhập bằng tài khoản quản trị trong `.env` |
| FR-007 | Dozzle xem log container của `cr-server`, chỉ đọc, qua Caddy tại `/dozzle/` với xác thực cơ bản |
| FR-008 | Dịch vụ `backup` sao lưu mỗi giờ, xoay vòng 48 bản theo giờ và 14 bản theo ngày, phát `crucible_backup_last_success_timestamp{target}`; có hướng dẫn và biên bản diễn tập khôi phục |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Trên môi trường chuẩn, dashboard "Phiên và sức chứa" hiện số phiên theo pha, hàng đợi, chỗ đã dùng khi tạo phiên thật |
| SC-002 | Bản `pg_dump` gần nhất khôi phục được vào một PostgreSQL mới, có biên bản thời gian |
| SC-003 | Bộ nhớ tổng của `cr-server` vẫn dưới 10 GiB (cộng `mem_limit`) |

## 5. Điểm đã làm rõ

### Phiên 16/12/2026 (trưởng nhóm giao tự quyết)

- Grafana đăng nhập bằng tài khoản quản trị trong `.env` thay vì Keycloak ở bản đầu: tránh sửa realm và client trong PR
  này; đăng nhập qua Keycloak ghi vào hướng phát triển.
- Cảnh báo được đánh giá trong Prometheus và hiện trên Grafana; chưa gửi ra kênh chat vì cần webhook của nhóm.
- Chia hai pull request: metric của M1 trước, hạ tầng giám sát và sao lưu sau.
- Sức chứa tính bằng bộ nhớ chứ không theo chỗ cố định (CR-MOD-M1 mục 5.1), nên phát `crucible_capacity_bytes{state}` làm
  số liệu gốc; `crucible_capacity_slots` chỉ quy đổi `total`, `free` theo chi phí phiên `network: none` của từng mức. Số
  chỗ đã dùng đọc từ `crucible_sessions`.
- `/metrics` của `runtime-api` ở cổng riêng `METRICS_PORT` (9464): Caddy chuyển mọi đường dẫn `/api/runtime/*` tới cổng
  API, đặt `/metrics` ở đó sẽ lộ ra ngoài.
- `crucible_session_ready_seconds` đo từ lúc cấp chỗ (`admitted_at`), không tính thời gian chờ trong hàng đợi (Q2 đo
  riêng bằng `crucible_session_queue_length`).
