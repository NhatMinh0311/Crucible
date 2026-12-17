# Đặc tả: Mất máy phiên, đối soát và dọn tài nguyên mồ côi

| Thuộc tính | Giá trị |
|---|---|
| Mã | 014-mat-may-phien |
| Module | M1 `runtime-api` |
| Mốc | MC (#23) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #23 |
| Tài liệu liên quan | CR-DOC-01 US-R4 (AC-R4.1, AC-R4.2); CR-MOD-M1 BR-M1.11, BR-M1.12, mục 3.3, mục 10; CR-DOC-02 mục 7.1, luồng mất máy phiên; CR-DOC-03 sự kiện `runtime.session.lost`; CR-DOC-04 mục 7.2 `crucible_orphan_resources`, mục 7.3 |

## 1. Mục tiêu

Khi máy phiên mất kết nối, các phiên đang chạy chuyển `LOST` trong 60 giây để M2, M3 cho học viên tiếp tục bằng phiên
mới; khi kết nối lại, môi trường cũ bị xóa. Đối soát định kỳ bảo đảm không còn container, mạng, bộ chuyển tiếp nào của
phiên đã kết thúc sau 2 phút.

Phần "dòng lệnh cho phân tích gian lận" trong tiêu đề issue đã có ở #14 (sự kiện `runtime.terminal.input-line`).

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Theo dõi máy phiên mỗi 10 giây (lần đọc `docker info` đã có), BR-M1.11 với `LAB_LOST_AFTER` | Bù giờ phiên thi (M3) |
| Đối soát định kỳ 60 giây (BR-M1.12), bỏ qua tài nguyên của phiên đang `PROVISIONING` | Thí nghiệm sự cố CH1 trên môi trường chuẩn (#25), làm sau khi triển khai |
| Chỉ số `crucible_orphan_resources{kind}`, luật cảnh báo "Tài nguyên mồ côi" (CR-DOC-04 mục 7.3) | |

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | Docker Engine của máy phiên không phản hồi liên tục quá `LAB_LOST_AFTER` (mặc định 45 giây): phiên `READY`, `EXPIRING` chuyển `LOST`, phát `runtime.session.lost` (`lostAt`), tính giờ máy tới `lostAt` (AC-R4.1) |
| FR-002 | Cùng lúc đó phiên `PROVISIONING` chuyển `FAILED` (`PROVISION_FAILED`, chi tiết "máy phiên mất kết nối khi dựng môi trường") và lần dựng đang chạy bị hủy |
| FR-003 | Phiên `PENDING` ở lại hàng đợi; trong lúc mất kết nối không cấp phiên nào; `queue.timeoutMinutes` vẫn áp dụng. Sức chứa bằng 0 trong lúc mất kết nối (CR-MOD-M1 mục 5.1) nên tạo, tăng chỗ đặt trước cũng bị báo không đủ chỗ |
| FR-004 | Yêu cầu tạo phiên mới trong lúc mất kết nối được nhận như bình thường và chờ ở `PENDING` |
| FR-005 | Kết nối lại: xóa môi trường của các phiên `LOST`, chuyển `TERMINATED` với lý do `NODE_LOST` và phát `runtime.session.terminated`; hàng đợi chạy lại |
| FR-006 | Đối soát mỗi 60 giây: xóa container, mạng, bộ chuyển tiếp mang nhãn của Crucible không thuộc phiên chưa kết thúc; bỏ qua tài nguyên của phiên `PROVISIONING`; phiên `READY`, `EXPIRING` mà container không còn chuyển `TERMINATED` (`ADMIN`) (BR-M1.12, AC-R4.2) |
| FR-007 | `crucible_orphan_resources{kind}` (`container`, `network`) = số tài nguyên mồ côi lần đối soát gần nhất thấy; cảnh báo khi lớn hơn 0 trong 5 phút |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Kiểm thử với trình điều khiển giả mất kết nối: phiên chạy chuyển `LOST` trong 60 giây đồng hồ giả, phiên đang dựng `FAILED`, phiên chờ giữ nguyên; kết nối lại thì phiên `LOST` thành `TERMINATED` `NODE_LOST`, môi trường bị xóa |
| SC-002 | Kiểm thử đối soát: tài nguyên mồ côi bị xóa trong một lượt, tài nguyên của phiên đang dựng không bị xóa, container bị xóa ngoài `runtime-api` làm phiên `TERMINATED` |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Phiên chưa chạy khi mất máy phiên: `PENDING` giữ trong hàng đợi, `PROVISIONING` chuyển `FAILED`; chỉ `READY`,
   `EXPIRING` chuyển `LOST`, đúng sơ đồ trạng thái của CR-DOC-02 mục 7.1. Sửa câu chữ BR-M1.11 cho khớp.
2. Tạo phiên mới trong lúc mất kết nối: nhận vào hàng đợi như khi hết chỗ; không thêm mã lỗi vào hợp đồng.
