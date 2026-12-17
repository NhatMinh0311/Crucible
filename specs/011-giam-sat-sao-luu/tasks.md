# Danh sách việc: Giám sát và sao lưu

- [x] T001 [US1] Gói `internal/metrics`, cổng `METRICS_PORT`. Kiểm chứng: `metrics.TestHandler`
- [x] T002 [US1] Chỉ số trạng thái đọc lúc lấy mẫu. Kiểm chứng: `session.TestMetrics`, `capacity.TestUsage`
- [x] T003 [US1] Chỉ số ghi tại chỗ: sẵn sàng, lệnh, dead-letter, terminal, HTTP. Kiểm chứng: `session.TestMetrics`, `httpapi.TestMetricsOperation`, `metrics.TestHTTP`
- [x] T004 [US1] CR-MOD-M1 mục 10.1, 12; CR-DOC-04 mục 7.2
- [x] T005 [US2] Prometheus, `node-exporter` trên `cr-server`, luật cảnh báo. Kiểm chứng: `promtool check config`, `promtool test rules` (CI job `deploy`); đích đều `up` trên môi trường chuẩn
- [x] T006 [US2] Grafana với ba dashboard, Dozzle, định tuyến qua Caddy. Kiểm chứng: chạy cục bộ (dashboard nạp được, chưa đăng nhập trả 401); SC-001 trên môi trường chuẩn (17/12/2026, sau triển khai `main-80ef508`: Grafana nạp ba dashboard, Prometheus lấy mẫu được `runtime-api` và node-exporter của hai máy, không có cảnh báo nào được kích hoạt; phiên thật của bước kiểm tra sau triển khai có trong `crucible_session_ready_seconds`, `crucible_exec_duration_seconds`, `crucible_http_requests_total`. Với một phiên luyện tập đang chạy, truy vấn của dashboard "Phiên và sức chứa" qua nguồn dữ liệu của Grafana cho: pha `READY=1`, mức `small=1`, hàng đợi 0 ở cả ba ưu tiên, bộ nhớ đã dùng 336 MiB trên 3,79 GiB, `crucible_lab_up=1`; phát hiện và sửa số chỗ của mức `large` không tồn tại)
- [x] T007 [US3] Dịch vụ `backup`, chỉ số lần thành công gần nhất. Kiểm chứng: chạy cục bộ ba lượt với `KEEP_HOURLY=2`, còn đúng hai bản theo giờ và một bản theo ngày
- [x] T008 [US3] Diễn tập khôi phục, biên bản (CR-DOC-04 mục 8.2, 17/12/2026). Kiểm chứng: SC-002
- [x] T009 Ngân sách bộ nhớ `cr-server`: tổng `mem_limit` 6,62 GiB. Kiểm chứng: SC-003
