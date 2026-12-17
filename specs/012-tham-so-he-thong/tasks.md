# Danh sách việc: Tham số hệ thống của M1

- [x] T001 Migration `0006_settings`. Kiểm chứng: `store` kiểm thử migration lên, xuống
- [x] T002 Bảng định nghĩa, kiểm giá trị trong `internal/settings`. Kiểm chứng: kiểm thử đơn vị bảng ca
- [x] T003 `settings.Store`: bộ nhớ đệm, `List`, `Update`, `History`. Kiểm chứng: kiểm thử với PostgreSQL (BR-M1.27)
- [x] T004 Ba operation trong `httpapi`, nối `Store` vào `main`. Kiểm chứng: `apitest` AC-P1.1–AC-P1.4, SC-002
- [x] T005 CR-MOD-M1 BR-M1.27, mục 7 (bảng `settings`). Kiểm chứng: tài liệu khớp mã
