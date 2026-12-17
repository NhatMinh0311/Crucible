# Đặc tả: Giám sát dùng CPU bất thường

| Thuộc tính | Giá trị |
|---|---|
| Mã | 013-giam-sat-cpu |
| Module | M1 `runtime-api` |
| Mốc | MC (#22) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #22 |
| Tài liệu liên quan | CR-DOC-01 US-R5 (AC-R5.1–AC-R5.4), mục 5.6 (`cpuAbuse.*`); CR-MOD-M1 BR-M1.22–BR-M1.25, mục 5.5; CR-DOC-03 mục 6 (khung `warning`); CR-DOC-04 mục 7.2; CR-DOC-05 I10 |

## 1. Mục tiêu

Phát hiện phiên dùng CPU bất thường để một học viên chạy tiến trình nặng không làm chậm terminal của người khác: cảnh
báo rồi kết thúc phiên luyện tập nếu tiếp diễn, báo giám thị với phiên thi, ghi nhận mỗi lần phát hiện để quản trị viên
xem.

Phần còn lại của #22 đã có từ trước: lấy mẫu bộ nhớ cao nhất, kết thúc phiên với `OUT_OF_MEMORY`, `ENVIRONMENT_FAILED`
khi container dừng (BR-M1.17).

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Lấy mẫu CPU của container phiên cùng lượt lấy mẫu bộ nhớ (15 giây), trung bình trượt theo `cpuAbuse.windowMinutes`, `cpuAbuse.graceMinutes` | Màn hình giám sát của giám thị (M3, AC-R5.2) |
| BR-M1.22–BR-M1.25: cảnh báo, kết thúc `RESOURCE_ABUSE`, báo `REPORTED`, bảng `resource_violations` | Tạm dừng lượt làm bài và giữ điểm (M2, M3 xử lý theo sự kiện `terminated`) |
| `listResourceViolations` (chỉ `ADMIN`) | |
| Chỉ số `crucible_session_cpu_ratio`, `crucible_resource_violations_total` (CR-DOC-04 mục 7.2) | |
| Bật lại mục I10 của bộ kiểm thử cách ly | |

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | Mỗi lượt lấy mẫu đọc tổng thời gian CPU của container; tỉ lệ của khoảng = thời gian CPU tăng thêm / (thời gian trôi qua × số CPU của mức tài nguyên) |
| FR-002 | Phiên `PRACTICE`, `EXAM` ở pha `READY`, `EXPIRING`, không `cpuIntensive`, đã có đủ dữ liệu một cửa sổ `cpuAbuse.windowMinutes`, có trung bình từ `cpuAbuse.ratio` trở lên là dùng CPU bất thường (BR-M1.22, AC-R5.4) |
| FR-003 | Phiên `PRACTICE`: khung `warning` mã `CPU_ABUSE` với `terminateAt`, sự kiện `resource-alert` (`WARNED`), ghi `resource_violations`; tới `terminateAt` trung bình `cpuAbuse.graceMinutes` vừa qua vẫn từ ngưỡng thì kết thúc `RESOURCE_ABUSE` và cập nhật cách xử lý thành `TERMINATED`, nếu không thì gỡ cảnh báo (BR-M1.23, AC-R5.1) |
| FR-004 | Phiên `EXAM`: không kết thúc; sự kiện `resource-alert` (`REPORTED`) và ghi `resource_violations`, tối đa một lần mỗi 10 phút cho một phiên (BR-M1.24, AC-R5.2) |
| FR-005 | `listResourceViolations`: lọc theo `ownerUserId`, `since`, giới hạn `limit`, mới nhất trước; chỉ `ADMIN` (AC-R5.3) |
| FR-006 | Không có biện pháp tự động theo số lần vi phạm (BR-M1.25) |
| FR-007 | Gỡ cảnh báo gửi khung `{"type":"warning-cleared","code":"CPU_ABUSE"}`; cảnh báo `IDLE` cũng được gỡ bằng `{"type":"warning-cleared","code":"IDLE"}` khi học viên thao tác lại (CR-DOC-03 mục 6, PR #92) |
| FR-008 | Sau khi gỡ cảnh báo, phiên luyện tập chỉ được xét lại khi có đủ dữ liệu một cửa sổ `cpuAbuse.windowMinutes` tính từ lúc gỡ |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Kiểm thử với số đo CPU giả: phiên luyện tập vượt ngưỡng bị cảnh báo rồi kết thúc; giảm trong thời gian chờ thì gỡ cảnh báo; phiên thi chỉ báo, tối đa một lần mỗi 10 phút; `cpuIntensive`, `LAB_CI` không bị xét |
| SC-002 | I10 của bộ kiểm thử cách ly đạt trên `cr-lab` với `cpuAbuse.*` đặt nhỏ |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Gỡ cảnh báo: thêm khung `warning-cleared` vào CR-DOC-03 mục 6 (PR #92), dùng chung cho `IDLE` và `CPU_ABUSE`.
2. Phát hiện lại sau khi gỡ cảnh báo: chờ đủ một cửa sổ `cpuAbuse.windowMinutes` mới tính từ lúc gỡ, như phiên mới.
