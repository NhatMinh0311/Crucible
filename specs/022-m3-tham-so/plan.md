# Kế hoạch kỹ thuật: Tham số hệ thống M3 (`/v1/settings`)

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/022-m3-tham-so/spec.md` |
| Issue | #46 |
| Phạm vi | `services/learning/`, `specs/022-m3-tham-so/`, `docs/08-nhat-ky-su-dung-ai.md` |

## 1. Dữ liệu (Flyway `V7__settings_history.sql`)

- Bảng `settings` đã được tạo và nạp 5 giá trị mặc định trong `V6__exams_and_time_adjustments.sql`.
- Migration `V7__settings_history.sql` tạo bảng `settings_history`:
  - `id BIGSERIAL PRIMARY KEY`
  - `key VARCHAR(64) NOT NULL REFERENCES settings(key) ON DELETE CASCADE`
  - `old_value NUMERIC(12, 4) NOT NULL`
  - `new_value NUMERIC(12, 4) NOT NULL`
  - `changed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
  - `changed_by UUID NOT NULL`
  - Chỉ mục `idx_settings_history_key_changed ON settings_history(key, changed_at DESC, id DESC)`.

## 2. Hợp đồng OpenAPI (`services/learning/api/openapi.yaml`)

- Bổ sung tag `settings` và 3 endpoint khớp khuôn chung `CR-DOC-03` mục 3.6:
  - `GET /v1/settings` (`listSettings`)
  - `PUT /v1/settings/{key}` (`updateSetting`)
  - `GET /v1/settings/{key}/history` (`listSettingChanges`)
- Bổ sung schemas `Setting`, `SettingListResponse`, `SettingUpdate`, `SettingChange`, `SettingChangeListResponse` và parameter `SettingKeyPath` (`type: string` để khóa lạ đi qua tầng ứng dụng trả `404 NOT_FOUND` chuẩn).

## 3. Tầng ứng dụng & API (`services/learning`)

- `SettingDefinition`: định nghĩa 5 tham số M3 (`key`, `defaultValue`, `minimum`, `maximum`, `unit`, `description`) theo `CR-MOD-M3` mục 11.2.
- `SettingHistoryEntity` & `SettingHistoryRepository` (`findByKeyOrderByChangedAtDescIdDesc`).
- `SettingsService`:
  - Kiểm tra `isAdmin` → `403 FORBIDDEN` nếu không phải `ADMIN`.
  - `listSettings`: đọc `settings` từ CSDL, ghép siêu dữ liệu `SettingDefinition`, trả đủ 5 mục theo thứ tự chuẩn (`updatedAt`/`updatedBy` để `null` khi `updatedBy == null`).
  - `updateSetting`: kiểm tra khóa tồn tại (`404 NOT_FOUND`), kiểm tra giá trị nguyên & thuộc `[min, max]` (`422 SETTING_OUT_OF_RANGE`), khóa dòng `settings` hoặc cập nhật trong `@Transactional`; nếu `oldValue.compareTo(newValue) == 0` thì bỏ qua ghi lịch sử; ngược lại lưu `settings` và chèn `settings_history`.
  - `listSettingChanges`: kiểm tra khóa tồn tại (`404 NOT_FOUND`), phân trang `page`/`size` mới nhất trước.
- `SettingsController`: triển khai `SettingsApi` sinh từ OpenAPI.

## 4. Kiểm thử

- Đơn vị (`SettingsControllerTest`): phân quyền `ADMIN` vs `STUDENT`/`INSTRUCTOR` (`403`), khóa lạ (`404`), giá trị ngoài khoảng & số thập phân (`422 SETTING_OUT_OF_RANGE`), giá trị không đổi không ghi lịch sử.
- Tích hợp Testcontainers PostgreSQL (`SettingsIntegrationTest`): kiểm chứng đầu cuối `AC-P1.1`–`AC-P1.4`, `BR-M3.23` gồm đọc danh sách, cập nhật + tra lịch sử phân trang, kỳ thi đã lên lịch giữ nguyên tham số cũ trong khi kỳ thi lên lịch mới nhận tham số mới ngay lập tức và tính `sessionUntil` mới.
