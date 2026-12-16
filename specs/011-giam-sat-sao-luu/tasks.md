# Danh sách việc: Giám sát và sao lưu

- [x] T001 [US1] Gói `internal/metrics`, cổng `METRICS_PORT`. Kiểm chứng: `metrics.TestHandler`
- [x] T002 [US1] Chỉ số trạng thái đọc lúc lấy mẫu. Kiểm chứng: `session.TestMetrics`, `capacity.TestUsage`
- [x] T003 [US1] Chỉ số ghi tại chỗ: sẵn sàng, lệnh, dead-letter, terminal, HTTP. Kiểm chứng: `session.TestMetrics`, `httpapi.TestMetricsOperation`, `metrics.TestHTTP`
- [x] T004 [US1] CR-MOD-M1 mục 10.1, 12; CR-DOC-04 mục 7.2
- [x] T005 [US2] Prometheus, `node-exporter` trên `cr-server`, luật cảnh báo. Kiểm chứng: `promtool check config`, `promtool test rules` (CI job `deploy`); đích đều `up` trên môi trường chuẩn
- [x] T006 [US2] Grafana với ba dashboard, Dozzle, định tuyến qua Caddy. Kiểm chứng: chạy cục bộ (dashboard nạp được, chưa đăng nhập trả 401); SC-001 trên môi trường chuẩn
- [x] T007 [US3] Dịch vụ `backup`, chỉ số lần thành công gần nhất. Kiểm chứng: chạy cục bộ ba lượt với `KEEP_HOURLY=2`, còn đúng hai bản theo giờ và một bản theo ngày
- [ ] T008 [US3] Diễn tập khôi phục, biên bản. Kiểm chứng: SC-002
- [x] T009 Ngân sách bộ nhớ `cr-server`: tổng `mem_limit` 6,31 GiB. Kiểm chứng: SC-003
