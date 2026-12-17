# Đặc tả: Màn hình tham số hệ thống (SCR-42)

| Thuộc tính | Giá trị |
|---|---|
| Mã | 016-man-tham-so |
| Module | Nền tảng (`web/src/shell/settings`), gọi API tham số của M1, M2, M3 |
| Mốc | MC (#5) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #5 |
| Tài liệu liên quan | CR-DOC-01 P04, mục 5.6, AC-P1.1–AC-P1.4; CR-DOC-10 UC22; CR-DOC-11 mục 7.6; CR-DOC-03 mục 3.6 |

## 1. Mục tiêu

Quản trị viên xem, sửa tham số hệ thống của cả ba module trên một màn hình: giá trị, mặc định, khoảng hợp lệ, phạm vi
hiệu lực, lịch sử sửa; xác nhận trước khi lưu. Module chưa cung cấp API tham số không làm hỏng các nhóm còn lại.

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Đọc, sửa, xem lịch sử tham số của M1 (`runtime-api` 1.5.0) và M2 (`content-api` 1.1.0) qua `/v1/settings` | Hiện thực API tham số của M2 (#37), M3 (#46) |
| Nhóm tham số của M3 (`exam.*`, `regrade.*`) hiển thị trạng thái chưa sẵn sàng cho tới khi M3 có API | Tham số kỹ thuật, bảo mật thuộc cấu hình triển khai |

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | Đường dẫn `/admin/settings`, chỉ vai trò `ADMIN`; mục "Tham số hệ thống" trong menu quản trị |
| FR-002 | Các nhóm (tab): Kỳ thi (`exam.*`, `regrade.defaultWindowDays`; M3), Phiên và đặt trước (`queue.*`, `reservation.*`; M1), Dùng CPU bất thường (`cpuAbuse.*`; M1), Hạn mức mặc định (`quota.*`; M1), Bản ghi phiên (`recording.*`; M1), Soạn bài, chấm (`grading.*`, `publish.*`, `answer.*`, `choice.*`; M2) |
| FR-003 | Mỗi tham số: tên theo khóa dịch, mô tả, ô giá trị kèm đơn vị, mặc định, khoảng hợp lệ, lần sửa gần nhất (người sửa, thời điểm); giá trị khác mặc định được đánh dấu |
| FR-004 | Ô giá trị kiểm tra ngay khi nhập: trong [`minimum`, `maximum`], số nguyên với đơn vị khác `RATIO`; ô sai được đánh dấu và khóa nút lưu (AC-P1.2) |
| FR-005 | Mỗi nhóm hiển thị câu phạm vi hiệu lực theo CR-DOC-01 mục 5.6 |
| FR-006 | "Lưu thay đổi (n)" mở hộp xác nhận liệt kê từng tham số với giá trị cũ, mới; xác nhận thì gửi `updateSetting` cho từng tham số; lỗi của tham số nào báo ở tham số đó, tham số khác vẫn lưu (AC-P1.1) |
| FR-007 | Nút lịch sử của mỗi tham số mở danh sách lần sửa (người sửa, thời điểm, giá trị cũ, mới), mới nhất trước, có phân trang (AC-P1.3) |
| FR-008 | Module trả 501 hoặc chưa có API tham số: nhóm của module hiện thông báo "module chưa cung cấp tham số", chỉ đọc. Module không phản hồi hoặc lỗi khác: nhóm báo lỗi, chỉ đọc, có nút thử lại. Các nhóm khác dùng bình thường |
| FR-009 | Văn bản hai ngôn ngữ; giờ theo giờ Việt Nam |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Vitest: kiểm tra khoảng, số nguyên; hộp xác nhận liệt kê đúng cũ, mới; lưu gọi đúng API của module sở hữu tham số; nhóm M2 trả 501 hiện chưa sẵn sàng, nhóm M1 vẫn sửa được |
| SC-002 | Trên môi trường chuẩn, sửa `queue.timeoutMinutes` từ SCR-42, lịch sử ghi lần sửa (AC-P1.3) |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Hai tham số `recording.*` thuộc nhóm mới "Bản ghi phiên"; cập nhật CR-DOC-11 mục 7.6.
2. Module chưa có API tham số (M3) hoặc trả 501 (M2): vẫn hiện tab, báo chưa sẵn sàng, chỉ đọc.

### Quyết định kỹ thuật

1. Tên hiển thị của tham số lấy từ khóa dịch theo khóa tham số; `description` của API dùng khi thiếu khóa dịch.
2. Lưu từng tham số một (API không có thao tác lưu nhiều tham số); thứ tự theo bảng, dừng ở lỗi mạng.
