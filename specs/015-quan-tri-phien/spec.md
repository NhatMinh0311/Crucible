# Đặc tả: Trang quản trị phiên và sức chứa (SCR-40), phòng thử của M1

| Thuộc tính | Giá trị |
|---|---|
| Mã | 015-quan-tri-phien |
| Module | M1 `runtime-api`, giao diện `web/src/modules/runtime` |
| Mốc | MC (#24) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #24 |
| Tài liệu liên quan | CR-DOC-01 R13, R16; CR-DOC-10 UC20; CR-DOC-11 SCR-40, mục 6; CR-MOD-M1 mục 5.1, 5.5, 9, BR-M1.22-BR-M1.25; CR-DOC-03 `runtime-api` |

## 1. Mục tiêu

Quản trị viên theo dõi máy phiên và can thiệp từ một màn hình: trạng thái kết nối, sức chứa theo mức tài nguyên, hàng
đợi, phiên đang chạy (lọc, sắp theo CPU, kết thúc, xem trực tiếp), đặt trước theo lịch, lần phát hiện dùng CPU bất
thường.

Màn hình đồng thời là nơi trình diễn M1 độc lập với M2, M3: tab "Phòng thử" cho quản trị viên tự tạo phiên, dùng
terminal, xem lại bản ghi, tạo đặt trước. Mọi chức năng của M1 vì vậy kiểm chứng được trên giao diện kể cả khi giao diện
của M2, M3 chưa có.

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| API đọc cho quản trị: danh sách phiên, danh sách đặt trước, trạng thái máy phiên | Trần hạn mức của giảng viên (SCR-41, UC19) |
| Mở quyền cho vai trò `ADMIN`: tạo phiên cho chính mình, vé xem trực tiếp, đọc bản ghi | Trang làm bài của học viên (SCR-12, M2) |
| Thành phần `<Terminal sessionId mode>` và thanh trạng thái phiên (CR-MOD-M1 mục 9), dùng lại được cho M2, M3 | Giám sát kỳ thi (SCR-27, M3) |
| Trình phát bản ghi asciicast | Sửa tham số hệ thống (SCR-42, #5) |
| Trang SCR-40: thẻ tóm tắt và các tab Phiên, Hàng đợi, Đặt trước, Dùng CPU bất thường, Phòng thử | |

## 3. Yêu cầu chức năng

### 3.1. API (`runtime-api` 1.5.0)

| Mã | Yêu cầu |
|---|---|
| FR-001 | `GET /v1/sessions` (`listSessions`), chỉ `ADMIN`: lọc theo pha (nhiều giá trị, mặc định các pha chưa kết thúc), độ ưu tiên, người dùng; sắp theo thời điểm tạo (mới nhất trước), theo CPU (cao nhất trước) hoặc theo vị trí hàng đợi; phân trang (`page` từ 0, `size` ≤ 100, kèm tổng số). Mỗi phiên kèm mức tài nguyên, image, tài khoản hạn mức, đặt trước, tỉ lệ CPU và bộ nhớ của lần lấy mẫu gần nhất (chỉ phiên đang chạy) |
| FR-002 | `GET /v1/reservations` (`listReservations`), `ADMIN` hoặc scope `runtime.reservations.write`: các đặt trước có khung giờ giao với [`from`, `to`), khoảng tối đa 92 ngày, sắp theo giờ bắt đầu |
| FR-003 | `GET /v1/lab` (`getLabStatus`), chỉ `ADMIN`: máy phiên đang kết nối hay không, lần phản hồi gần nhất, thời điểm bắt đầu mất kết nối, runtime cách ly, bộ nhớ tổng, dành riêng, dành cho phiên; số phiên chờ, đang chạy; theo từng mức tài nguyên: bộ nhớ một chỗ, tổng số chỗ, đang dùng, đặt trước đang giữ, còn trống |
| FR-004 | `createSession` nhận thêm vai trò `ADMIN` với điều kiện `ownerUserId` trùng `sub` của người gọi; khác thì 403 `FORBIDDEN`. Quy tắc hàng đợi, hạn mức, đặt trước giữ nguyên |
| FR-005 | `createViewTicket` nhận thêm vai trò `ADMIN`; người xem là người gọi, ghi vào nhật ký truy cập như vé do M3 xin |
| FR-006 | `getRecording` nhận thêm vai trò `ADMIN` |
| FR-007 | Thời gian trả về theo UTC; người dùng không phải `ADMIN` (không có scope tương ứng) gọi ba API mới nhận 403 |

### 3.2. Giao diện

| Mã | Yêu cầu |
|---|---|
| FR-010 | SCR-40 chỉ vai trò `ADMIN` vào được; dữ liệu tự làm mới mỗi 10 giây khi tab trình duyệt đang hiển thị |
| FR-011 | Thẻ tóm tắt: trạng thái kết nối máy phiên (mất kết nối thì nổi bật kèm thời điểm bắt đầu), bộ nhớ, số phiên chờ, đang chạy; sức chứa theo mức `small`, `medium`, `large` |
| FR-012 | Tab Phiên: bảng phiên đang chạy lọc theo pha, độ ưu tiên, người dùng; sắp theo CPU; hành động xem trực tiếp, kết thúc. Kết thúc mở hộp xác nhận nêu người dùng, image, thời gian còn lại; xác nhận thì kết thúc với lý do `ADMIN` |
| FR-013 | Tab Hàng đợi: phiên `PENDING` theo vị trí, độ ưu tiên, thời gian đã chờ |
| FR-014 | Tab Đặt trước: đặt trước theo tuần (chọn tuần), số chỗ đang dùng trên số chỗ giữ; tạo, đổi số chỗ hoặc giờ, hủy đặt trước, báo phần thiếu và khung giờ gợi ý khi không đủ chỗ (dùng `findCapacityWindows`) |
| FR-015 | Tab Dùng CPU bất thường: danh sách từ `listResourceViolations`, lọc theo người dùng |
| FR-016 | Tab Phòng thử: tạo phiên cho chính mình (chọn image từ danh sách mẫu hoặc nhập, mức tài nguyên, độ ưu tiên, thời lượng; có thể gắn đặt trước), thanh trạng thái phiên (pha, vị trí hàng đợi, thời gian còn lại, gia hạn, cảnh báo không hoạt động và dùng CPU), terminal tương tác, kết thúc phiên; danh sách phiên đã kết thúc gần đây của mình kèm nút xem lại bản ghi |
| FR-017 | Thành phần `<Terminal sessionId mode>`: xin vé (`createTerminalTicket` hoặc `createViewTicket`), kết nối WebSocket, tự kết nối lại theo mã đóng (CR-MOD-M1 mục 9), co giãn theo khung; chế độ `VIEW` không gửi phím |
| FR-018 | Trình phát bản ghi: tải asciicast qua `url` của `getRecording`, phát, tạm dừng, tua, đổi tốc độ |
| FR-019 | Văn bản giao diện hai ngôn ngữ (`vi`, `en`); thời gian hiển thị theo múi giờ của trình duyệt |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Kiểm thử API: ba API mới trả đúng dữ liệu, lọc, sắp, phân trang; người không phải `ADMIN` nhận 403; `ADMIN` tạo phiên cho người khác nhận 403 |
| SC-002 | Kiểm thử giao diện (Vitest): SCR-40 hiển thị trạng thái mất kết nối, hộp xác nhận kết thúc gọi đúng API, Terminal chế độ `VIEW` không gửi phím |
| SC-003 | Trên môi trường chuẩn, quản trị viên đi hết kịch bản trình diễn trong mục 6 chỉ bằng SCR-40 |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Bổ sung hợp đồng bằng các API riêng (`listSessions`, `listReservations`, `getLabStatus`), không gộp một API tổng hợp.
2. Dữ liệu tự làm mới mỗi 10 giây; không dùng kênh đẩy.
3. Bố cục: thẻ tóm tắt ở trên, các tab ở dưới.
4. Kết thúc phiên: hộp xác nhận, lý do `ADMIN`, không bắt nhập ghi chú.
5. Giao diện phải trình diễn được M1 khi M2, M3 chưa hoàn thành: quản trị viên tự tạo phiên và dùng terminal, xem
   trực tiếp phiên khác, xem lại bản ghi, tạo đặt trước. Đặt trong tab "Phòng thử" của SCR-40, không thêm màn hình.

### Quyết định kỹ thuật

1. `ADMIN` chỉ tạo phiên cho chính mình để không mạo danh học viên; vé terminal tương tác vẫn chỉ cấp cho chủ phiên.
2. Môi trường của phiên thử là `RenderedEnvironment` tối giản: image, mức tài nguyên, thời lượng; danh sách image mẫu
   lấy từ cấu hình giao diện, `runtime-api` vẫn kiểm tra tiền tố image được phép.
3. Tỉ lệ CPU trong `listSessions` là trung bình của chuỗi mẫu đang giữ (BR-M1.22), không đọc lại Docker Engine theo yêu cầu.

## 6. Kịch bản trình diễn (SC-003)

1. Mở SCR-40: máy phiên kết nối, sức chứa theo mức.
2. Phòng thử: tạo phiên `small` với image mẫu, terminal mở khi phiên `READY`; chạy vài lệnh, gia hạn.
3. Tạo thêm phiên tới khi hết chỗ: phiên mới ở tab Hàng đợi với vị trí; kết thúc một phiên, phiên chờ được cấp.
4. Chạy vòng lặp tốn CPU trong một phiên: tab Phiên sắp phiên đó lên đầu; sau cửa sổ phát hiện, thanh trạng thái báo
   cảnh báo, tab Dùng CPU bất thường có bản ghi.
5. Từ tab Phiên, xem trực tiếp phiên đang chạy; kết thúc phiên qua hộp xác nhận.
6. Xem lại bản ghi của phiên vừa kết thúc.
7. Tab Đặt trước: tạo đặt trước giờ tới; thẻ sức chứa giảm số chỗ còn trống; tạo phiên gắn đặt trước được cấp ngay.
