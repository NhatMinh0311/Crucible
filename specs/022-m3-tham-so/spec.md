# Đặc tả tính năng: Tham số hệ thống M3 (`/v1/settings`)

| Thuộc tính | Giá trị |
|---|---|
| Nhánh | `feat/m3-tham-so` |
| Ngày tạo | 24/12/2026 |
| Trạng thái | Đã duyệt |
| Issue | #46 |
| Tài liệu tham chiếu | `CR-DOC-01` mục 5.6 (`P04`, `AC-P1.1`–`AC-P1.4`), `CR-DOC-03` mục 3.6, `CR-MOD-M3` (`BR-M3.23`, mục 3.1 & 11.2) |

## 1. Mục tiêu

Hoàn thiện API quản trị 5 tham số hệ thống thuộc sở hữu module M3 (`learning-service`) theo khuôn dạng chung `CR-DOC-03` mục 3.6 để màn hình `SCR-42` đọc, sửa và xem lịch sử thay đổi mà không cần khởi động lại dịch vụ:

| Khóa | Mặc định | Khoảng hợp lệ | Đơn vị | Phạm vi hiệu lực |
|---|---|---|---|---|
| `exam.maxDurationMinutes` | `180` | `30`–`300` | `MINUTES` | Chốt vào kỳ thi khi lên lịch |
| `exam.autoCompensationMaxMinutes` | `15` | `0`–`60` | `MINUTES` | Chốt vào kỳ thi khi lên lịch |
| `exam.extraTimeMaxMinutes` | `30` | `0`–`120` | `MINUTES` | Chốt vào kỳ thi khi lên lịch |
| `exam.waitingRoomMinutes` | `15` | `5`–`60` | `MINUTES` | Chốt vào kỳ thi khi lên lịch |
| `regrade.defaultWindowDays` | `7` | `1`–`30` | `DAYS` | Giá trị mặc định khi lên lịch kỳ thi |

## 2. Tiêu chí chấp nhận

- **US1 — Đọc danh sách tham số (`AC-P1.1`, `BR-M3.23`):**
  - `GET /v1/settings` chỉ cho vai trò `ADMIN`; vai trò khác nhận `403 FORBIDDEN`.
  - Trả về `{ items: Setting[] }` gồm đủ 5 tham số M3 theo thứ tự cố định, kèm `value`, `defaultValue`, `minimum`, `maximum`, `unit`, `description`; `updatedAt` và `updatedBy` chỉ có khi tham số từng được chỉnh sửa (`updated_by != null`).
- **US2 — Cập nhật tham số và ghi lịch sử (`AC-P1.1`, `AC-P1.2`, `AC-P1.3`, `BR-M3.23`):**
  - `PUT /v1/settings/{key}` chỉ cho vai trò `ADMIN`; vai trò khác nhận `403 FORBIDDEN`.
  - Khóa không thuộc 5 tham số M3 trả `404 NOT_FOUND`.
  - Giá trị nằm ngoài `[minimum, maximum]` hoặc không phải số nguyên (cả 5 tham số có đơn vị `MINUTES`/`DAYS`, khác `RATIO`) trả `422 SETTING_OUT_OF_RANGE`.
  - Giá trị mới bằng giá trị hiện hành trả `200 OK` và **không** ghi thêm dòng vào `settings_history` (`CR-DOC-03` mục 3.6).
  - Giá trị thay đổi cập nhật `settings` (`value`, `updated_at`, `updated_by`) và chèn 1 dòng vào `settings_history` trong cùng transaction.
- **US3 — Tra cứu lịch sử thay đổi (`AC-P1.3`, `BR-M3.23`):**
  - `GET /v1/settings/{key}/history?page=0&size=20` chỉ cho `ADMIN`; khóa lạ trả `404 NOT_FOUND`; trả về `{ items: SettingChange[] }` sắp xếp mới nhất trước (`changed_at DESC, id DESC`).
- **US4 — Hiệu lực với kỳ thi mới và bảo toàn kỳ thi đã lên lịch (`AC-P1.2`, `AC-P1.4`):**
  - Kỳ thi lên lịch sau khi sửa tham số nhận ngay giá trị mới (không cần khởi động lại dịch vụ) và tính `sessionUntil` theo trần mới.
  - Kỳ thi đã lên lịch trước đó giữ nguyên 4 giá trị `exam.*` đã chốt và `sessionUntil` cũ.

## 3. Trường hợp biên

1. `PUT /v1/settings/{key}` truyền số thập phân (ví dụ `15.5`) cho tham số `MINUTES`/`DAYS`: từ chối `422 SETTING_OUT_OF_RANGE`.
2. `PUT /v1/settings/{key}` truyền giá trị bằng đúng giá trị đang lưu (ví dụ `15` khi đang là `15` hoặc `15.0000`): không ghi lịch sử, giữ nguyên `updatedAt`/`updatedBy`.
3. Nối client màn hình `SCR-42` tại `web/src/shell/settings/settingsApi.ts` nằm ngoài đường dẫn riêng M3 nên tách PR riêng sau khi API M3 được merge.

## 4. Điểm cần làm rõ

Không còn điểm mờ nghiệp vụ; toàn bộ khóa, khoảng giá trị, mã lỗi và định dạng phản hồi đã chốt tại `CR-DOC-01` mục 5.6, `CR-DOC-03` mục 3.6 và `CR-MOD-M3` `BR-M3.23`.
