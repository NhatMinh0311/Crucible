# Đặc tả: Tham số hệ thống của M1

| Thuộc tính | Giá trị |
|---|---|
| Mã | 012-tham-so-he-thong |
| Module | M1 `runtime-api` |
| Mốc | MC (#20) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #20 |
| Tài liệu liên quan | CR-DOC-01 mục 5.6, US-P1 (AC-P1.1–AC-P1.4); CR-DOC-03 mục 3.6; CR-MOD-M1 BR-M1.27, mục 7 |

## 1. Mục tiêu

Quản trị viên xem, sửa và xem lịch sử 11 tham số nghiệp vụ của M1 (CR-DOC-01 mục 5.6) qua `listSettings`,
`updateSetting`, `listSettingChanges`, giá trị mới có hiệu lực mà không khởi động lại `runtime-api`. Đây là module đầu
tiên hiện thực khuôn dạng chung của CR-DOC-03 mục 3.6; M2, M3 làm theo.

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Bảng `settings`, `settings_history` (migration mới); nguồn tham số đọc CSDL qua bộ nhớ đệm thay `settings.Defaults` | Giao diện SCR-42 (#5) |
| Ba operation của hợp đồng, chỉ vai trò `ADMIN` | Tham số của M2, M3 |
| Hiệu lực theo bảng "Có hiệu lực" của CR-DOC-01 mục 5.6 | Dùng `cpuAbuse.*` (thuộc #22; tham số đã sửa được lưu, #22 đọc) |

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | `listSettings` trả đủ 11 khóa với giá trị hiện hành, mặc định, khoảng hợp lệ, đơn vị, mô tả, lần sửa gần nhất (AC-P1.1) |
| FR-002 | `updateSetting` kiểm khoảng [`minimum`, `maximum`] và tính nguyên với đơn vị phút, ngày, số lượng, chỗ × giờ; không hợp lệ trả 422 `SETTING_OUT_OF_RANGE`; khóa không có trả 404 (AC-P1.2); giá trị bằng giá trị hiện hành thì trả 200, không ghi lịch sử; sửa đồng thời thì lần sau ghi đè; ghi `settings` và `settings_history` trong một transaction (AC-P1.3, BR-M1.27) |
| FR-003 | `listSettingChanges` trả lịch sử của một khóa, mới nhất trước, phân trang `page`, `size` (AC-P1.3) |
| FR-004 | Người không có vai trò `ADMIN` nhận 403 `FORBIDDEN` ở cả ba operation (AC-P1.1) |
| FR-005 | Nguồn tham số đọc CSDL lúc khởi động rồi qua bộ nhớ đệm làm mới ở nền khi cũ hơn 30 giây; đọc tham số không bao giờ chờ CSDL (được gọi cả trong transaction đang giữ kết nối); bản dịch vụ nhận sửa ghi giá trị mới vào bộ nhớ đệm ngay; CSDL lỗi thì giữ giá trị đã đọc gần nhất (AC-P1.4, BR-M1.27) |
| FR-006 | Hiệu lực theo CR-DOC-01 mục 5.6: `quota.default*` khi tạo tài khoản hạn mức mới; `reservation.maxCapacityRatio` với đặt trước mới; `recording.*` ở lần xóa định kỳ kế tiếp; tham số còn lại với thao tác mới |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Kiểm thử API mang mã AC-P1.1–AC-P1.4 đạt: 403 với vai trò khác, 422 ngoài khoảng, lịch sử đúng, giá trị mới có hiệu lực không khởi động lại |
| SC-002 | Sửa `queue.timeoutMinutes` rồi tạo phiên chờ: phiên hết hạn chờ theo giá trị mới (BR-M1.8) |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Khóa không tồn tại: sửa hợp đồng (PR #89, `runtime-api` 1.4.0): tham số đường dẫn `key` thành chuỗi để trả 404 đúng
   AC-P1.2; `Setting.updatedAt` chỉ có khi tham số đã được sửa.
2. Giá trị không nguyên cho đơn vị `MINUTES`, `DAYS`, `COUNT`, `SLOT_HOURS`: 422 `SETTING_OUT_OF_RANGE`, `detail` ghi
   rõ phải là số nguyên.
3. Sửa đồng thời: lần sau ghi đè; lịch sử ghi đủ cả hai lần (`old_value` của lần sau là giá trị lần trước vừa ghi).
4. Sửa với giá trị bằng giá trị hiện hành: trả 200 với tham số hiện hành, không ghi lịch sử.

## 6. Điểm làm rõ bổ sung (17/12/2026, theo review PR #91)

- `reservation.leadMinutes` được chốt vào đặt trước khi tạo (cột `reservations.lead_minutes`, migration `0007`); khung
  giữ chỗ và mốc chặn đổi giờ (BR-M1.32) của đặt trước đã tạo dùng giá trị đã chốt. Đặt trước có trước migration nhận
  15, mặc định hiện hành.
- `queue.timeoutMinutes` áp dụng cả với phiên đang chờ, ở lượt xếp hàng kế tiếp.
- Hai dòng tương ứng được thêm vào bảng "Có hiệu lực" của CR-DOC-01 mục 5.6.
