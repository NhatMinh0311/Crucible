# Đặc tả: Bộ kiểm thử cách ly I1–I13 và cấu hình bắt buộc của máy phiên

| Thuộc tính | Giá trị |
|---|---|
| Mã | 010-kiem-thu-cach-ly |
| Module | M1 `runtime-api`, hạ tầng máy phiên |
| Mốc | MB (#18) |
| Trạng thái | Đã duyệt (16/12/2026, trưởng nhóm giao tự quyết thiết kế các issue MB) |
| Ngày lập | 16/12/2026 |
| Issue | #18 |
| Tài liệu liên quan | CR-DOC-05 mục 4.1, 5, 6.1; CR-DOC-01 Q6; CR-DOC-04 mục 3.4; ADR-0016; `infra/cloud-init/cr-lab.yaml` |
| Yêu cầu ban đầu | #18 "Bộ kiểm thử cách ly I1-I13 và cấu hình bắt buộc của máy phiên" |

## 1. Mục tiêu

Kiểm chứng tự động, trên máy phiên thật (gVisor), rằng học viên có quyền root trong môi trường không vượt được ranh giới
cách ly (CR-DOC-05 mục 6.1, Q6), và cấu hình bắt buộc của Docker Engine trên máy phiên (CR-DOC-05 mục 5) đang có hiệu lực.

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| I1–I9, I11–I13 và cấu hình máy phiên (`default-runtime`, `no-new-privileges`, `icc`, lớp ghi 1 GiB) | I10 (phát hiện dùng CPU bất thường, #22, mốc MC): kiểm thử có sẵn, bỏ qua kèm lý do cho tới khi #22 xong |
| Chạy trên `cr-lab` qua `DOCKER_HOST=ssh://`, và trong CI (gVisor của runner) với các mục không cần hạ tầng thật | Quét tự động OWASP ZAP, Trivy (CR-DOC-05 mục 6.2) |

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | Bộ kiểm thử là gói Go `services/runtime/internal/isolation`, chỉ biên dịch với build tag `isolation`, chạy bằng `go test -tags isolation ./internal/isolation/` |
| FR-002 | Phiên được dựng bằng chính trình điều khiển Docker của `runtime-api` (cùng giới hạn, capability, mạng, bộ công cụ); hành vi thử chạy trong môi trường với quyền root như học viên (exec `RESTORE`) |
| FR-003 | Mỗi mục I1–I13 là một kiểm thử con mang mã của nó; mục đạt khi hành vi bị chặn |
| FR-004 | Tham số qua biến môi trường: `DOCKER_HOST`, `TEST_SESSION_RUNTIME` (mặc định `runsc`), `ISOLATION_SERVER_ADDR` (địa chỉ `cr-server` cho I3), `ISOLATION_MIRROR_CONTAINER`, `ISOLATION_MIRROR_NETWORK` (máy chủ gói thật cho I1, I3, I4, I5 phía `mirror`, I11, I12, I13), `ISOLATION_LAB_HOST=1` (kiểm cấu hình Docker Engine của máy phiên). Thiếu tham số của mục nào thì mục đó bỏ qua kèm lý do, không báo đạt |
| FR-005 | Kiểm tra cấu hình bắt buộc của Docker Engine trên máy phiên: container không khai báo runtime chạy bằng `runsc`; tiến trình có `NoNewPrivs = 1`; mạng `bridge` mặc định tắt `icc`; lớp ghi của container giới hạn 1 GiB |
| FR-006 | CI chạy bộ kiểm thử trong bước gVisor; trên môi trường chuẩn, trưởng nhóm chạy sau mỗi lần thay đổi cấu hình máy phiên hoặc M1 (CR-DOC-05 mục 6.1) và ghi kết quả vào CR-DOC-05 mục 6.1 |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Trên `cr-lab`, mọi mục trong phạm vi đạt, không mục nào bị bỏ qua ngoài I10 |
| SC-002 | Trong CI, các mục không cần hạ tầng thật đạt; mục cần hạ tầng bỏ qua có lý do |

## 5. Điểm đã làm rõ

### Phiên 16/12/2026 (trưởng nhóm giao tự quyết)

- Hình thức: CR-DOC-05 mô tả bộ kiểm thử là "một bài lab đặc biệt". Chưa có trình chạy bài lab (M2) trên môi trường chuẩn,
  nên bộ kiểm thử được hiện thực bằng kiểm thử Go dùng trình điều khiển của M1; các bước thử giữ nguyên nội dung để có
  thể chuyển thành bài lab sau. CR-DOC-05 mục 6.1 cập nhật đường dẫn.
- I10 phụ thuộc #22 (mốc MC): bỏ qua có lý do thay vì tự hiện thực phát hiện CPU trong #18.
