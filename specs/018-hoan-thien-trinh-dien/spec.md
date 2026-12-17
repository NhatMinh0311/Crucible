# Đặc tả: Hoàn thiện trình diễn M1 độc lập

| Thuộc tính | Giá trị |
|---|---|
| Mã | 018-hoan-thien-trinh-dien |
| Module | M1 `runtime-api`, giao diện `web/src/modules/runtime` |
| Mốc | MC (#106) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #106 |
| Tài liệu liên quan | Spec 015 (SCR-40, phòng thử); CR-MOD-M1 BR-M1.9, BR-M1.16, BR-M1.26, BR-M1.29, BR-M1.30; CR-DOC-03 mục 7 (lệnh kiểm tra); `runtime-api` `execInSession`, `getCapacity` |

## 1. Mục tiêu

Trình diễn trọn vẹn chức năng của M1 trên giao diện khi giao diện của M2, M3 chưa có. **Các phần trong đặc tả này phục vụ
trình diễn và kiểm chứng**: học viên, giảng viên dùng cùng chức năng qua giao diện của M2 (trang làm bài, chấm) và M3
(lên lịch thi, giám sát). Các phần này chỉ dành cho vai trò `ADMIN`.

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Phòng thử nâng cao: mạng `mirror`, capability `NET_ADMIN`, tệp khởi tạo, script `setup`, `cpuIntensive` | Soạn đặc tả bài lab (M2, SCR-24) |
| Chạy lệnh kiểm tra (`execInSession`) trên phiên thử của chính quản trị viên | Chấm điểm theo bước (M2) |
| Xem trước sức chứa (`getCapacity`) khi tạo đặt trước | Lên lịch kỳ thi (M3, SCR-26) |
| Nhật ký sự kiện `runtime.*` và sổ giờ máy của một phiên | Hàng đợi sự kiện RabbitMQ, bên nhận sự kiện (M2, M3) |

## 3. Yêu cầu chức năng

### 3.1. API (`runtime-api` 1.6.0)

| Mã | Yêu cầu |
|---|---|
| FR-001 | `execInSession` nhận thêm vai trò `ADMIN` với phiên thử của chính mình (chủ phiên và nhãn `sandbox: admin`); phiên khác, kể cả phiên thật mà quản trị viên là chủ, trả 404 như phiên không tồn tại. Quy tắc chạy lệnh giữ nguyên (BR-M1.16, BR-M1.30, CR-DOC-03 mục 7) |
| FR-002 | `GET /v1/sessions/{sessionId}/events` (`listSessionEvents`), chỉ `ADMIN`: các sự kiện M1 đã ghi cho phiên (mã, số thứ tự, loại, thời điểm ghi, thời điểm gửi đi, dữ liệu) theo thứ tự ghi; kèm dòng sổ giờ máy khi phiên đã kết thúc (tài khoản hạn mức, đầu tuần, số phút). Dữ liệu gồm dòng lệnh đã nhập và địa chỉ IP; mỗi lần đọc được ghi nhật ký kèm `sub`. Sự kiện được giữ 7 ngày sau khi gửi: phiên không tồn tại trả 404, sự kiện đã bị dọn trả danh sách rỗng |

### 3.2. Giao diện

| Mã | Yêu cầu |
|---|---|
| FR-010 | Phòng thử, phần "Nâng cao" (thu gọn mặc định): mạng `none`/`mirror`; `NET_ADMIN`; `cpuIntensive`; danh sách tệp (đường dẫn, nội dung, quyền, tối đa 20); script `setup` (tối đa 65536 ký tự). Máy chủ từ chối capability hoặc image không được phép (`ENVIRONMENT_NOT_ALLOWED`) thì hiện lỗi |
| FR-011 | Phòng thử, khi phiên `READY`/`EXPIRING`: khung "Lệnh kiểm tra" chọn `CHECK`/`RESTORE`, thời hạn 1–15 giây với `CHECK`, 1–60 giây với `RESTORE`, script (tối đa 16384 ký tự); kết quả gồm mã thoát, hết thời hạn, lệnh không hợp lệ, thời gian chạy, stdout, stderr (hiển thị dạng văn bản) |
| FR-012 | Form tạo đặt trước: khi mức, giờ bắt đầu, giờ kết thúc hợp lệ thì hiện sức chứa của khung (`getCapacity`: tổng, đã đặt trước, còn đặt được) trước khi bấm tạo; số chỗ yêu cầu vượt phần còn lại thì cảnh báo |
| FR-013 | Nhật ký sự kiện: mở từ tab Phiên (phiên bất kỳ) và Phòng thử (phiên đang chọn); bảng loại sự kiện, thời điểm, đã gửi hay chưa, dữ liệu (JSON thu gọn, mở rộng được); dòng sổ giờ máy ở đầu |
| FR-014 | Văn bản hai ngôn ngữ; giờ Việt Nam |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Kiểm thử API: `ADMIN` chạy lệnh trên phiên thử của mình được, phiên khác (kể cả phiên thật của chính mình) 404, người không phải `ADMIN` không có scope 403; `listSessionEvents` trả đúng sự kiện theo thứ tự, sổ giờ máy sau khi phiên kết thúc, 403 với người không phải `ADMIN` |
| SC-002 | Vitest: phần nâng cao gửi đúng `environment`; khung lệnh kiểm tra gửi đúng thân và hiển thị kết quả; xem trước sức chứa; nhật ký sự kiện |
| SC-003 | Trên môi trường chuẩn: phiên `mirror` cài gói qua máy chủ gói; `NET_ADMIN` thêm luật tường lửa; `setup` lỗi làm phiên `FAILED`; lệnh `CHECK` trả mã thoát; nhật ký có `ready`, `terminal.connected`, `terminated` |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Làm cả bốn phần; các phần chỉ phục vụ trình diễn được ghi rõ trong đặc tả và tài liệu module để sau còn biết.

### Quyết định kỹ thuật

1. Nhật ký đọc từ bảng outbox (`subject` là mã phiên) thay vì lưu riêng: dữ liệu chính là thứ M2, M3 nhận; giới hạn 7 ngày
   chấp nhận được cho trình diễn. Thêm chỉ mục theo `subject`.
2. `ADMIN` chỉ chạy lệnh trên phiên của chính mình, như quyền tạo phiên thử (spec 015), không chạy lệnh trong phiên học viên.
