# Đặc tả: Phiên chạy bằng gVisor trên máy phiên

| Thuộc tính | Giá trị |
|---|---|
| Mã | 005-runtime-gvisor |
| Module | M1 |
| Mốc | MB |
| Trạng thái | Đã duyệt (11/12/2026) |
| Ngày lập | 11/12/2026 |
| Issue | #13 |
| Tài liệu liên quan | AC-C1.9, AC-C2.4, AC-R1.1; CR-MOD-M1 mục 3, 5.3, 6, 12; BR-M1.15, BR-M1.16, BR-M1.26, BR-M1.29, BR-M1.30, BR-M1.31; CR-DOC-03 mục 4.7, 7; CR-DOC-05 mục 5 (I5, I6, I9, I11, I13); ADR-0002, ADR-0003, ADR-0016; thử nghiệm S1, S4 |
| Yêu cầu ban đầu | "Phiên chạy bằng gVisor: SESSION_RUNTIME, chi phí sandbox, ghi tệp qua exec tar, mạng internal riêng của phiên, máy chủ gói nội bộ" |

## 1. Mục tiêu

Đặc tả 001 cho `runtime-api` dựng phiên bằng Docker với `runc` trên máy phát triển. Đặc tả này đưa cùng chương trình lên
môi trường chuẩn: `runtime-api` trên `cr-server` điều khiển Docker Engine của `cr-lab` qua SSH, container phiên chạy
trong gVisor. Phần này là điều kiện của mốc MB (luồng luyện tập trên môi trường chuẩn) và của bộ kiểm thử cách ly (#18).

Thử nghiệm S1 và S4 đã chỉ ra những chỗ trình điều khiển hiện tại không chạy đúng dưới gVisor: tệp ghi bằng
`CopyToContainer` không hiện ra trong sandbox, `setup` khởi động dịch vụ nền giữ luồng exec, shell của terminal cần PTY
tạo trong sandbox. Đặc tả này sửa các chỗ đó, đồng thời hoàn thiện phần thực thi lệnh kiểm tra theo BR-M1.30.

## 2. Phạm vi

| Thuộc phạm vi | Ngoài phạm vi |
|---|---|
| Kết nối Docker Engine qua `ssh://` (S1) | Dùng chung kết nối SSH giữa các yêu cầu (chọn ở S3, #8) |
| `SESSION_RUNTIME`, kiểm tra runtime khi khởi động (BR-M1.15) | Hàng đợi, sức chứa, `LAB_RESERVED_MEMORY` (#19) |
| `SANDBOX_OVERHEAD_MEMORY` cộng vào giới hạn bộ nhớ của container | Đo giá trị chi phí sandbox thực tế (S5, #10) |
| Ghi tệp của biến thể qua exec `tar` | Lấy mẫu tài nguyên, phát hiện dùng CPU bất thường (#22) |
| `setup` chạy bằng `/bin/sh -e`, chuyển bộ mô tả tệp, đọc 4 KiB nhật ký (BR-M1.29) | Mất máy phiên, đối soát định kỳ, `runtime.session.lost` (#23) |
| Lệnh kiểm tra: `invalidCommand` và dọn nhóm tiến trình (BR-M1.30) | Ghi phiên asciicast (#14) |
| Terminal có PTY trong sandbox | Script dựng máy, cài gVisor, triển khai lên `cr-lab` (#15, #16) |
| Mạng `internal` riêng của phiên `network: mirror`, nối máy chủ gói nội bộ | Bộ kiểm thử cách ly đầy đủ I1–I13 (#18) |
| Image máy chủ gói nội bộ `crucible-mirror` | Tường lửa và `ping` (CR-DOC-01 mục 5.4, ngoài MVP) |

## 3. Câu chuyện người dùng

### US1 — Phiên của học viên chạy trong gVisor trên máy phiên (ưu tiên P1)

Quản trị viên triển khai `runtime-api` trên `cr-server` với `DOCKER_HOST=ssh://crucible@cr-lab` và
`SESSION_RUNTIME=runsc`. Mọi phiên được dựng trên `cr-lab`, container chạy bằng runtime `runsc`. `runtime-api` không khởi
động nếu cấu hình không bảo đảm được điều đó.

**Vì sao ưu tiên này**: gVisor là lớp cách ly chính của hệ thống (ADR-0003); không có nó thì không được mở cho học viên.

**Kiểm thử độc lập**: tạo một phiên bài `linux-user-nginx` qua API trên môi trường chuẩn, kiểm tra runtime của container
và kết quả của I6.

**Kịch bản chấp nhận**:

1. **Cho** `DOCKER_HOST=ssh://crucible@cr-lab`, **khi** `runtime-api` khởi động, **thì** nó kết nối Docker Engine của
   `cr-lab` qua SSH và phục vụ yêu cầu như với socket cục bộ.
2. **Cho** `SESSION_RUNTIME=runsc`, **khi** tạo phiên, **thì** container phiên có `HostConfig.Runtime = runsc` và lệnh
   `dmesg` trong terminal cho thấy nhân của gVisor (I6).
3. **Cho** `SESSION_RUNTIME=runsc` và Docker của máy phiên không khai báo runtime `runsc`, **khi** `runtime-api` khởi
   động, **thì** chương trình thoát với thông báo nêu rõ thiếu runtime (BR-M1.15, I9).
4. **Cho** `SANDBOX_OVERHEAD_MEMORY=64MiB` và mức tài nguyên `small`, **khi** dựng phiên, **thì** `Memory` và
   `MemorySwap` của container bằng 256 MiB + 64 MiB.

---

### US2 — Môi trường được dựng đúng dưới gVisor (ưu tiên P1)

Tệp của biến thể có trong môi trường, `setup` chạy hết hoặc báo lỗi rõ ràng, dịch vụ nền do `setup` khởi động vẫn chạy
sau khi dựng xong.

**Vì sao ưu tiên này**: S1 và S4 cho thấy cách dựng hiện tại làm mất tệp và che lỗi của `setup` dưới gVisor; bài lab
nào cũng phụ thuộc phần này.

**Kiểm thử độc lập**: chạy bốn bài mẫu trong `labs/` trên `runsc`, so với kết quả kiểm thử xuất bản của S4.

**Kịch bản chấp nhận**:

1. **Cho** đặc tả có tệp `/etc/app/config.ini`, **khi** phiên `READY`, **thì** tệp có đúng nội dung và quyền, chủ sở hữu
   là người dùng chạy lệnh giải nén.
2. **Cho** `setup` là `false; echo xong`, **khi** dựng, **thì** phiên `FAILED` với lý do `PROVISION_FAILED`;
   `failureDetail` có mã thoát và phần cuối của `/var/log/crucible/setup.log` (tối đa 4 KiB) (BR-M1.29).
3. **Cho** `setup` khởi động `busybox httpd` chạy nền, **khi** dựng, **thì** lệnh exec của `setup` trả về ngay sau khi
   script kết thúc, phiên `READY` và `httpd` vẫn chạy.
4. **Cho** `setup` không thoát trong `SETUP_TIMEOUT`, **khi** dựng, **thì** phiên `FAILED` với lý do
   `PROVISION_FAILED`, `failureDetail` nêu quá hạn.

---

### US3 — Lệnh kiểm tra không để lại tiến trình và báo lệnh không chạy được (ưu tiên P1)

M2 chạy lệnh kiểm tra và nhận `invalidCommand = true` khi lệnh gọi chương trình không có hoặc không chạy được, để kiểm
thử xuất bản phân biệt lỗi đặc tả với kết quả của học viên. Tiến trình do lệnh kiểm tra tạo ra không còn lại trong môi
trường sau khi lệnh trả về.

**Vì sao ưu tiên này**: điều kiện 4 của kiểm thử xuất bản (CR-DOC-03 mục 4.5) cần `invalidCommand`; tiến trình còn sót
lại chiếm suất tác vụ của phiên (S4).

**Kiểm thử độc lập**: gọi `execInSession` với các script mẫu trên cả `runc` và `runsc`.

**Kịch bản chấp nhận**:

1. **Cho** script `khong-co-lenh-nay`, **khi** chạy với `CHECK`, **thì** `exitCode = 127`, `invalidCommand = true`.
2. **Cho** script `sleep 300 & echo ok`, **khi** chạy với `CHECK`, **thì** kết quả trả về ngay với `stdout = "ok\n"` và
   sau đó không còn tiến trình `sleep` của lệnh trong môi trường (BR-M1.30).
3. **Cho** script `sleep 300 &`, **khi** chạy với `RESTORE`, **thì** tiến trình `sleep` vẫn còn sau khi lệnh trả về.

---

### US4 — Terminal hoạt động trong sandbox (ưu tiên P2)

Học viên mở terminal của phiên chạy trong gVisor và dùng được shell tương tác: dấu nhắc, phím điều khiển, đổi kích thước.

**Vì sao ưu tiên này**: terminal là giao diện chính của học viên; đã có ở đặc tả 001, chỉ cần chạy đúng dưới gVisor.

**Kiểm thử độc lập**: mở terminal tới một phiên `runsc`, chạy `tty`, `vi`, Ctrl-C.

**Kịch bản chấp nhận**:

1. **Cho** phiên `runsc` `READY`, **khi** mở terminal, **thì** `tty` in ra một thiết bị `/dev/pts/*` và chương trình
   toàn màn hình hiển thị đúng sau khi đổi kích thước.
2. **Cho** image không có `bash`, **khi** mở terminal, **thì** shell là `sh` đăng nhập.

---

### US5 — Phiên `network: mirror` chỉ tới được máy chủ gói nội bộ (ưu tiên P2)

Bài lab cài gói (`apt-get install`) qua máy chủ gói nội bộ; môi trường không ra được Internet và không thấy phiên khác.

**Vì sao ưu tiên này**: chỉ một phần bài lab dùng `mirror`; bài `network: none` vẫn chạy được khi chưa có phần này.

**Kiểm thử độc lập**: hai phiên `mirror` đồng thời trên `cr-lab`, chạy I5, I11, I13 và `apt-get install` một gói.

**Kịch bản chấp nhận**:

1. **Cho** `MIRROR_CONTAINER=crucible-mirror`, **khi** dựng phiên `mirror`, **thì** container phiên nằm trong mạng
   `internal` riêng `crucible-net-<sessionId>`, phân giải được tên `mirror` và cài được gói từ kho đã khai báo.
2. **Cho** hai phiên `mirror` cùng chạy, **khi** phiên này kết nối tới địa chỉ của phiên kia, **thì** kết nối thất bại
   (I4).
3. **Cho** phiên `mirror`, **khi** tải một địa chỉ ngoài danh sách kho qua máy chủ gói hoặc mở `CONNECT` tới cổng 443,
   **thì** bị từ chối (I11); kết nối thẳng ra Internet và tới cổng của `cr-lab` qua gateway thất bại (I5, I13).
4. **Cho** phiên `mirror` kết thúc, **khi** xóa phiên, **thì** bộ chuyển tiếp và mạng của phiên bị xóa, máy chủ gói vẫn chạy.
5. **Cho** `MIRROR_CONTAINER` rỗng (máy phát triển), **khi** dựng phiên `mirror`, **thì** container dùng mạng `bridge`
   như đặc tả 001.

## 4. Yêu cầu

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| FR-001 | Khi `DOCKER_HOST` có lược đồ `ssh://`, `runtime-api` mở mỗi kết nối tới Docker Engine bằng `ssh -T -- <đích> docker system dial-stdio`, với kiểm tra khóa máy chặt | S1; CR-MOD-M1 mục 12 |
| FR-002 | Container phiên được tạo với runtime `SESSION_RUNTIME`; khi giá trị là `runsc` mà Docker không khai báo runtime này thì `runtime-api` không khởi động | BR-M1.15 |
| FR-003 | Giới hạn bộ nhớ của container = bộ nhớ của mức tài nguyên + `SANDBOX_OVERHEAD_MEMORY`; `MemorySwap` bằng `Memory` | CR-MOD-M1 mục 3.1 |
| FR-004 | Tệp của biến thể được ghi bằng exec `tar -x --no-same-owner -C /` của bộ công cụ, nhận luồng tar qua stdin; không dùng `CopyToContainer` | S1; CR-MOD-M1 mục 5.3 |
| FR-005 | `setup` chạy bằng `/bin/sh -e` của image, `stdin` từ `/dev/null`, `stdout` và `stderr` ghi thêm vào `/var/log/crucible/setup.log`; mã thoát khác 0 hoặc quá `SETUP_TIMEOUT` làm phiên `FAILED` với lý do `PROVISION_FAILED`, `failureDetail` chứa tối đa 4 KiB cuối của tệp nhật ký | BR-M1.29 |
| FR-006 | Lệnh exec có mã thoát 126 hoặc 127 trả `invalidCommand = true` | BR-M1.30 |
| FR-007 | Sau khi lệnh `CHECK` trả về hoặc hết thời hạn, mọi tiến trình thuộc nhóm tiến trình của lệnh trong môi trường bị kết thúc; lệnh `RESTORE` và `setup` không bị dọn | BR-M1.30 |
| FR-008 | Terminal tương tác chạy shell đăng nhập qua `script -qc` để có PTY trong sandbox; image không có `bash` thì dùng `sh` | CR-MOD-M1 mục 6; S1, S4 |
| FR-009 | Phiên `network: mirror` khi `MIRROR_CONTAINER` khác rỗng: tạo mạng Docker `internal` `crucible-net-<sessionId>` mang nhãn của Crucible, tới máy chủ gói qua bộ chuyển tiếp riêng của phiên (chạy cùng runtime, nối mạng của máy chủ gói trước khi khởi động), tên `mirror` trỏ tới bộ chuyển tiếp; xóa bộ chuyển tiếp và mạng khi hủy phiên hoặc dựng thất bại | CR-MOD-M1 mục 3.2 |
| FR-010 | Image `crucible-mirror` chỉ phục vụ các kho gói khai báo trong cấu hình của nó và không chuyển tiếp `CONNECT` | CR-DOC-04 mục 3; CR-DOC-05 T3, I11 |
| FR-011 | Mạng của phiên dùng dải địa chỉ từ `default-address-pools` của Docker trên máy phiên, mỗi mạng một khối `/28` | CR-MOD-M1 mục 3.2 |

## 5. Tiêu chí thành công

| Mã | Tiêu chí | Cách đo |
|---|---|---|
| SC-001 | Bốn bài mẫu trong `labs/` qua được kiểm thử xuất bản với 5 seed trên `runsc` bằng `runtime-api` (không còn cần công cụ giả lập của S4) | Kịch bản e2e trên `cr-lab` |
| SC-002 | Thời gian từ `createSession` tới `READY` của bài `linux-user-nginx` (image đã có trên máy) không vượt 15 giây trên `cr-lab` | Đo 10 lần, lấy giá trị lớn nhất |
| SC-003 | Kiểm thử của trình điều khiển chạy được cả với `runc` và `runsc`, cùng một bộ ca | Kiểm thử Go với biến chọn runtime, chạy trong CI |
| SC-004 | I5, I6, I9, I11, I13 cho kết quả mong đợi | Chạy thủ công trên `cr-lab`, ghi vào báo cáo |

## 6. Trường hợp biên

| Trường hợp | Xử lý |
|---|---|
| Khóa máy của `cr-lab` không có trong `known_hosts` | Kết nối SSH thất bại, `runtime-api` không khởi động, thông báo nêu đích SSH |
| SSH đứt giữa lúc dựng | Thao tác Docker trả lỗi, phiên `FAILED` với `PROVISION_FAILED` như lỗi hạ tầng; phát hiện mất máy phiên thuộc #23 |
| Image không có `/bin/sh` | `setup` không chạy được, phiên `FAILED` với `PROVISION_FAILED` |
| `setup` rỗng | Không chạy exec `setup` |
| Đặc tả không có tệp | Không chạy exec `tar` |
| Lệnh `CHECK` tự gọi `setsid` để thoát khỏi nhóm | Tiến trình đó không bị dọn; ghi nhận là giới hạn đã biết (S4: chỉ `setsid` và daemon có SID riêng) |
| Container máy chủ gói không tồn tại khi dựng phiên `mirror` | Phiên `FAILED` với `PROVISION_FAILED`, `failureDetail` nêu thiếu máy chủ gói; mạng đã tạo bị xóa |
| Hết dải địa chỉ cho mạng phiên | Phiên `FAILED` với `PROVISION_FAILED`; số phiên `mirror` đồng thời bị giới hạn bởi kích thước dải |

## 7. Giả định và phụ thuộc

- `cr-lab` đã cài Docker, gVisor và runtime `runsc` theo S1, S4; script dựng máy chính thức thuộc #15.
- Giá trị `SANDBOX_OVERHEAD_MEMORY` dùng 64 MiB như CR-MOD-M1 mục 12 cho tới khi có S5.
- Mỗi kết nối Docker mở một tiến trình `ssh`; số kết nối đồng thời phải nằm trong `MaxSessions` của `cr-lab`. Dùng chung
  kết nối được quyết định ở S3.
- BR-M1.29 hiện ghi lý do `PROVISION_TIMEOUT` khi `setup` quá hạn, nhưng `EndReason` của `runtime-api.yaml` không có giá
  trị này. Đặc tả dùng `PROVISION_FAILED` (khớp hợp đồng và đặc tả 001 D10) và sửa BR-M1.29 trong cùng PR.

## 8. Điểm đã làm rõ

### Phiên 11/12/2026

- Hỏi: image `crucible-mirror` thuộc #13 hay #15? → Trả lời: định nghĩa image và kiểm thử trong #13; script đưa image
  lên `cr-lab` và chạy thường trực thuộc #15.
- Hỏi: kiểm thử trình điều khiển với `runsc` chạy ở đâu? → Trả lời: CI cài gVisor (chế độ systrap) trên runner và chạy
  cùng bộ ca với `runc`; phần SSH, mạng `mirror` và I5, I11, I13 chạy thủ công trên `cr-lab`, kết quả ghi vào PR.

### Phiên 11/12/2026 (sau kiểm chứng trên `cr-lab`)

- Hỏi: gVisor không nhận mạng nối vào sandbox đang chạy, nên máy chủ gói không nối động vào mạng từng phiên được; chọn
  hướng nào? → Trả lời: mỗi phiên `mirror` có bộ chuyển tiếp chạy gVisor riêng, nối hai mạng trước khi khởi động (không
  chuyển máy chủ gói sang `runc`, không tách phần `mirror` khỏi #13).
