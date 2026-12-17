# Đặc tả: Hạn mức giảng viên (phần hạn mức của SCR-41)

| Thuộc tính | Giá trị |
|---|---|
| Mã | 017-han-muc-giang-vien |
| Module | M1, giao diện `web/src/modules/runtime` |
| Mốc | MC (#102) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #102 |
| Tài liệu liên quan | CR-DOC-01 R05, AC-R2.7, AC-R2.8; CR-DOC-10 UC19; CR-DOC-11 SCR-41; CR-MOD-M1 BR-M1.2, BR-M1.3, BR-M1.18–BR-M1.21; `runtime-api` `listQuotaAccounts`, `putQuotaAccount` |

## 1. Mục tiêu

Quản trị viên đặt trần hạn mức cho từng giảng viên và theo dõi mức đã dùng trên giao diện, không phải gọi API tay. Cùng với
SCR-40, M1 trình diễn được đầy đủ việc phân bổ tài nguyên khi giao diện của M3 chưa có.

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Trần của giảng viên (tài khoản không có cha, `instructor:<mã người dùng>`): giờ máy mỗi tuần, phiên đồng thời, chỗ × giờ đặt trước mỗi tháng | Hạn mức của lớp (tài khoản con): M3 chia trên SCR-21; ở đây chỉ xem |
| Mức đã dùng trong tuần, tháng; phần đã chia cho các lớp | Tài khoản, vai trò: quản lý trên Keycloak (liên kết tới trang quản trị Keycloak) |
| Thêm trần cho giảng viên chưa có tài khoản hạn mức | Lịch sử dùng CPU bất thường theo người dùng: đã có ở tab "Dùng CPU bất thường" của SCR-40 (lọc theo người dùng) |

Không đổi hợp đồng: dùng `listQuotaAccounts` (`rootOnly`, `parentRef`) và `putQuotaAccount` đã có.

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | Đường dẫn `/admin/quotas`, chỉ vai trò `ADMIN`; mục "Hạn mức giảng viên" trong menu quản trị |
| FR-002 | Bảng các tài khoản không có cha: mã, giờ máy mỗi tuần (đã dùng / trần, đã chia cho lớp), phiên đồng thời (đang chạy / trần), chỗ × giờ đặt trước trong tháng (đã dùng / ngân sách); mức dùng từ 90% trở lên được đánh dấu |
| FR-003 | Mở một dòng thì hiện các lớp đã được chia (tài khoản con): mã lớp, giờ máy, phiên đồng thời, đã dùng; chỉ xem |
| FR-004 | Sửa trần qua hộp thoại: ba giá trị trong khoảng hợp đồng (0–100000 phút, 0–500 phiên, 0–100000 chỗ × giờ); giờ máy nhỏ hơn phần đã chia cho lớp bị máy chủ từ chối (422 `QUOTA_CEILING_EXCEEDED`), thông báo tại hộp thoại |
| FR-005 | Thêm trần cho giảng viên: nhập mã người dùng (UUID trong Keycloak), tạo tài khoản `instructor:<mã>`; giá trị điền sẵn lấy từ tham số `quota.default*` (spec 012) |
| FR-006 | Liên kết tới trang quản trị người dùng của Keycloak để tra mã người dùng và vai trò |
| FR-007 | Văn bản hai ngôn ngữ; dữ liệu tự làm mới 10 giây khi tab đang hiển thị |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Vitest: bảng hiện đúng đã dùng / trần, đánh dấu ≥ 90%; sửa trần gọi `putQuotaAccount` với đúng thân; 422 hiện tại hộp thoại; thêm giảng viên dùng mã `instructor:<uuid>` và giá trị mặc định từ tham số; mã không phải UUID bị chặn |
| SC-002 | Trên môi trường chuẩn: đặt trần cho một giảng viên, tạo phiên thử thấy giờ máy đã dùng tăng |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Phần hạn mức của SCR-41 do M1 làm ngay; tài khoản, vai trò để Keycloak.

### Quyết định kỹ thuật

1. Trang riêng `/admin/quotas` trong `web/src/modules/runtime` (SCR-41 là màn hình riêng theo CR-DOC-11), không thành tab
   của SCR-40.
2. M1 không lưu tên người dùng: hiển thị mã tài khoản hạn mức; tra tên trên Keycloak.
