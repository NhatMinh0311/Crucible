# Danh sách việc: Tham số hệ thống M3 (`/v1/settings`)

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/022-m3-tham-so/spec.md` |
| Kế hoạch | `specs/022-m3-tham-so/plan.md` |
| Issue | #46 |

- [x] T001 Tạo migration `V7__settings_history.sql` cho bảng `settings_history` và chỉ mục truy vấn mới nhất trước
- [x] T002 Mở rộng `services/learning/api/openapi.yaml` thêm tag `settings`, 3 endpoint `/v1/settings*` và schemas tương ứng
- [x] T003 Tạo `SettingDefinition`, `SettingHistoryEntity`, `SettingHistoryRepository`
- [x] T004 Hiện thực `SettingsService` và `SettingsController` (`BR-M3.23`, `AC-P1.1`–`AC-P1.4`)
- [x] T005 Viết kiểm thử đơn vị `SettingsControllerTest` và kiểm thử tích hợp Testcontainers `SettingsIntegrationTest`
- [x] T006 Chạy kiểm tra cục bộ (`compileTestJava`, unit tests), cập nhật `docs/08-nhat-ky-su-dung-ai.md`, commit và push nhánh `feat/m3-tham-so`
