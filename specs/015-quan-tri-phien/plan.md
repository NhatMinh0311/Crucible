# Kế hoạch: Trang quản trị phiên và sức chứa (SCR-40), phòng thử của M1

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `spec.md` |
| Trạng thái | Đã duyệt (17/12/2026) |
| Phụ thuộc | Hợp đồng `runtime-api` 1.5.0 (#95) |

## 1. `runtime-api`

| Thành phần | Thiết kế |
|---|---|
| `store/admin.go` | `ListSessionsPage` (lọc pha, độ ưu tiên, người dùng; `ORDER BY created_at DESC, id DESC`, `LIMIT`/`OFFSET`, đếm tổng); `ListSessionsAll` (tối đa 5000 phiên mới nhất cho sắp trong bộ nhớ); `ListReservationsBetween` (chưa hủy, giao khoảng); `CountSessions` |
| Mẫu tài nguyên | `SampleResources` ghi `live[id]` = {thời điểm, CPU tích lũy, bộ nhớ, tỉ lệ CPU so với lần trước} cho mọi phiên đang chạy, dưới khóa riêng `liveMu` để API không chờ một lượt lấy mẫu; bỏ phiên không còn chạy |
| `AdminList` | Sắp `createdAt` bằng SQL; `cpu`, `queuePosition` nạp hết rồi sắp ổn định (khóa chính, rồi `createdAt` giảm dần, `id`), phiên thiếu khóa xếp sau; vị trí hàng đợi theo `capacity.Order` như `getSession` |
| `LabStatus` | `connected` = lần đọc gần nhất thành công và không `lost`; `lostSince` từ `labLostAt` (đặt khi phát hiện mất); sức chứa từ `capacityState` + `State.Usage`, một chỗ = `Costs.Session(profile, "none")` như `crucible_capacity_slots` |
| Quyền | `CreateSession`: scope hoặc (`ADMIN` và `ownerUserId` = `sub`); `CreateViewTicket`: scope hoặc (`ADMIN` và `viewerUserId` = `sub`); `GetRecording`: scope hoặc `ADMIN` (ghi nhật ký kèm `sub`) |

## 2. Giao diện (`web/src/modules/runtime`)

| Thành phần | Thiết kế |
|---|---|
| Gọi API | `openapi-fetch` với kiểu sinh từ `runtime-api.yaml` (`npm run gen:api`); React Query, `refetchInterval` 10 giây, chỉ khi tab hiển thị |
| `Terminal` | `@xterm/xterm` + `@xterm/addon-fit`; xin vé theo chế độ, mở WebSocket với subprotocol `crucible.terminal.v1`; khung nhị phân là dữ liệu terminal, khung văn bản là trạng thái; gửi `resize` khi đổi kích thước; xử lý mã đóng theo CR-DOC-03 mục 6; chế độ `VIEW` không gửi phím |
| Thanh trạng thái phiên | Pha, vị trí hàng đợi, thời gian còn lại (đếm ngược theo `expiresAt`), nút gia hạn, cảnh báo `IDLE`/`CPU_ABUSE` (từ khung `warning`, gỡ bằng `warning-cleared`) |
| Trình phát bản ghi | `asciinema-player` đọc asciicast từ `url` của `getRecording` |
| SCR-40 | Thẻ tóm tắt (`getLabStatus`); tab Phiên (`listSessions`, sắp CPU, xem trực tiếp, kết thúc qua hộp xác nhận), Hàng đợi (`listSessions?phase=PENDING&sort=queuePosition`), Đặt trước (`listReservations` theo tuần, tạo/đổi/hủy, `findCapacityWindows` khi thiếu chỗ), Dùng CPU bất thường (`listResourceViolations`), Phòng thử (tạo phiên với `ownerUserId` = `sub` của người dùng, Terminal, bản ghi) |
| Ngôn ngữ | Khóa trong `locales/{vi,en}/runtime.json` |

## 3. Kiểm thử

| Mức | Nội dung |
|---|---|
| API (`apitest/admin_test.go`) | SC-001: quyền, lọc, sắp, phân trang, sức chứa, mất kết nối, đặt trước |
| Giao diện (Vitest) | SC-002: thẻ tóm tắt khi mất kết nối, hộp xác nhận kết thúc gọi đúng API, Terminal `VIEW` không gửi phím, xử lý mã đóng |
| Môi trường chuẩn | SC-003: kịch bản mục 6 của đặc tả |
