# Danh sách việc: Giám sát dùng CPU bất thường

- [x] T001 `driver.Stats` (Docker, giả), lấy mẫu tài nguyên. Kiểm chứng: kiểm thử trình điều khiển đọc CPU tăng
- [x] T002 Migration `0008_resource_violations`, hàm `store`. Kiểm chứng: kiểm thử `store`
- [x] T003 Chuỗi mẫu CPU, quy tắc BR-M1.22–BR-M1.25 trong `session`. Kiểm chứng: kiểm thử AC-R5.1, AC-R5.2, AC-R5.4
- [x] T004 Khung `warning-cleared` cho `CPU_ABUSE`, `IDLE`. Kiểm chứng: kiểm thử `session`, `terminal`
- [x] T005 `listResourceViolations`. Kiểm chứng: `apitest` AC-R5.3
- [x] T006 Chỉ số `crucible_session_cpu_ratio`, `crucible_resource_violations_total`; luật cảnh báo nếu cần. Kiểm chứng: kiểm thử `metrics`
- [x] T007 CR-MOD-M1 BR-M1.22–BR-M1.25, mục 5.5; CR-DOC-05 I10. Kiểm chứng: tài liệu khớp mã
- [ ] T008 SC-002 trên môi trường chuẩn sau triển khai
