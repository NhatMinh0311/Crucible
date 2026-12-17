# Kế hoạch: Tham số hệ thống của M1

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `spec.md` |
| Trạng thái | Đã duyệt (17/12/2026) |
| Phụ thuộc | PR #89 (hợp đồng `runtime-api` 1.4.0) |

## 1. Dữ liệu (migration `0006_settings`)

| Bảng | Cột |
|---|---|
| `settings` | `key` text khóa chính, `value` numeric, `updated_at` timestamptz, `updated_by` uuid; chỉ có dòng của tham số đã sửa |
| `settings_history` | `id` bigserial, `key` text, `old_value`, `new_value` numeric, `changed_at` timestamptz, `changed_by` uuid; chỉ mục (`key`, `changed_at` giảm dần, `id` giảm dần) |

## 2. Gói `internal/settings`

| Thành phần | Thiết kế |
|---|---|
| Bảng định nghĩa | 11 khóa với mặc định, khoảng hợp lệ, đơn vị, tính nguyên, mô tả theo CR-DOC-01 mục 5.6; `Values` thêm `cpuAbuse.*` cho #22 |
| `Store` | Hiện thực `Source`: bộ nhớ đệm làm mới khi cũ hơn 30 giây lúc `Get`; CSDL lỗi thì giữ giá trị đã đọc và ghi cảnh báo; `List`, `Update`, `History` |
| `Update` | Một transaction: `pg_advisory_xact_lock` theo khóa (tuần tự hóa cả khi khóa chưa có dòng), đọc giá trị hiện hành, bằng thì không ghi, khác thì upsert `settings` và chèn `settings_history`; sau commit cập nhật bộ nhớ đệm |
| `Defaults` | Giữ cho kiểm thử và khi chưa có CSDL |

## 3. API (`internal/httpapi/settings.go`)

`ListSettings`, `UpdateSetting`, `ListSettingChanges`: kiểm vai trò `ADMIN` (403 `FORBIDDEN`); khóa không có trong bảng
định nghĩa trả 404; lỗi kiểm giá trị trả 422 `SETTING_OUT_OF_RANGE`; người sửa là `sub` của token.

## 4. Kiểm thử

| Kiểm thử | Nội dung |
|---|---|
| `settings` (đơn vị) | Kiểm khoảng, tính nguyên, `Values` dựng đúng từ dòng đã sửa |
| `settings` (CSDL) | Sửa ghi lịch sử trong cùng transaction; trùng giá trị không ghi; hai lần sửa đồng thời ghi đủ hai dòng lịch sử, `old_value` nối tiếp; bộ nhớ đệm hết hạn đọc lại; CSDL lỗi giữ giá trị cũ |
| `apitest` | AC-P1.1 403 với vai trò khác; AC-P1.2 422 ngoài khoảng, 422 không nguyên, 404 khóa lạ; AC-P1.3 lịch sử mới nhất trước, phân trang; AC-P1.4 sửa `queue.timeoutMinutes` có hiệu lực không khởi động lại (SC-002) |
