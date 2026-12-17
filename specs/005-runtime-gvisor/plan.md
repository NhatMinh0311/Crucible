# Kế hoạch: Phiên chạy bằng gVisor trên máy phiên

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/005-runtime-gvisor/spec.md` |
| Module | M1 |
| Ngày lập | 11/12/2026 |

## 1. Tóm tắt

Trình điều khiển `docker` nhận thêm bốn cấu hình: đích SSH, runtime của container, chi phí bộ nhớ của sandbox và tên
container máy chủ gói. Mọi thao tác bên trong môi trường (ghi tệp, `setup`, lệnh kiểm tra, terminal) đi qua exec với các
lớp bọc chạy bằng bộ công cụ chỉ đọc, nên cùng một mã chạy đúng trên cả `runc` và `runsc`. Không đổi hợp đồng, không
thêm bảng dữ liệu.

## 2. Bối cảnh kỹ thuật

| Mục | Giá trị |
|---|---|
| Ngôn ngữ, phiên bản | Go theo `services/runtime/go.mod` |
| Thư viện chính | `github.com/moby/moby/client` (đang dùng); `os/exec` cho tiến trình `ssh`; không thêm thư viện |
| Lưu trữ | Không thay đổi |
| Kiểm thử | Kiểm thử đơn vị Go; kiểm thử trình điều khiển với Docker Engine thật, chạy hai lần với `runc` và `runsc` trong CI; kiểm thử thủ công trên `cr-lab` |
| Ràng buộc | Bộ công cụ BusyBox 1.37 tại `/opt/crucible/bin`; gVisor release-20261019.0 trên `cr-lab` (S4); 512 tác vụ mỗi phiên |

## 3. Kiểm tra theo hiến pháp

| Nguyên tắc | Đạt | Ghi chú |
|---|---|---|
| I. Yêu cầu dẫn từ tài liệu đã duyệt; không còn điểm chưa làm rõ | Có | Hai điểm đã làm rõ ngày 11/12/2026 (spec mục 8) |
| II. Hợp đồng: không đổi, hoặc thay đổi được tách thành pull request riêng | Có | `invalidCommand`, `PROVISION_FAILED` đã có trong `runtime-api.yaml` |
| III. Mỗi `AC-*`, `BR-*` được hiện thực có kiểm thử mang mã | Có | Mục 8 |
| IV. Chỉ sửa mã trong module; phụ thuộc module khác được ghi ở mục 7 | Có | Chỉ `services/runtime`, `images/`, CI và tài liệu M1 |
| V. Bí mật, log, migration, metric theo quy định | Có | Khóa SSH nằm ngoài kho mã, do #15 cấp; không migration |

## 4. Cấu trúc mã

```text
services/runtime/
├── cmd/runtime-api/main.go              Truyền cấu hình mới cho trình điều khiển
├── internal/config/config.go            SESSION_RUNTIME, SANDBOX_OVERHEAD_MEMORY, MIRROR_CONTAINER
├── internal/driver/driver.go            ExecResult.InvalidCommand
├── internal/driver/docker/
│   ├── docker.go                        Options; kiểm tra runtime; Provision, Exec, Attach, Destroy theo mục 5
│   ├── ssh.go                           Kết nối Docker Engine qua `ssh ... docker system dial-stdio`
│   ├── ssh_test.go                      Phân tích DOCKER_HOST, kết nối giả bằng tiến trình thay cho ssh
│   ├── wrap.go                          Script lớp bọc của setup và lệnh kiểm tra
│   ├── network.go                       Mạng internal của phiên, nối máy chủ gói
│   └── docker_test.go                   Thêm ca US2, US3, US4, US5; chọn runtime theo TEST_SESSION_RUNTIME
└── internal/httpapi/server.go           Trả invalidCommand
images/crucible-mirror/
├── Dockerfile                           apt-cacher-ng trên Debian
└── acng.conf                            Chỉ phục vụ kho khai báo, không chuyển tiếp CONNECT
.github/workflows/ci.yml                 Job runtime cài gVisor, chạy kiểm thử trình điều khiển với runsc
docs/modules/m1-runtime.md               Sửa BR-M1.29; bổ sung mục 3.2, 5.3, 6, 12
images/README.md                         Danh mục image thêm crucible-mirror
```

## 5. Lựa chọn kỹ thuật

| Vấn đề | Lựa chọn | Lý do | Phương án khác đã xét |
|---|---|---|---|
| Kết nối SSH | Khi `DOCKER_HOST` bắt đầu bằng `ssh://`: tạo client với `WithHost("http://docker")` và `WithDialContext`; mỗi lần quay số chạy `ssh -T -o BatchMode=yes -o StrictHostKeyChecking=yes [-p cổng] -- <người dùng>@<máy> docker system dial-stdio`, bọc stdin/stdout thành `net.Conn` có `CloseWrite` | Moby client không hỗ trợ `ssh://` (S1); `CloseWrite` cần cho exec có stdin (ghi tệp); dùng `ssh` của hệ thống để dùng lại `known_hosts`, khóa và cấu hình của máy | Thư viện `golang.org/x/crypto/ssh`: phải tự xử lý `known_hosts`, khóa; gói `connhelper` của Docker CLI: kéo theo cả Docker CLI |
| Kiểm tra runtime | `New` đọc `Info().Runtimes`; `SESSION_RUNTIME` khác `runc` mà không có trong danh sách thì trả lỗi, `main` thoát | BR-M1.15, I9 | Chỉ dựa vào `default-runtime`: S1 cho thấy Docker vẫn nhận runtime khác |
| Chi phí sandbox | Trình điều khiển cộng `SANDBOX_OVERHEAD_MEMORY` vào `Memory`, `MemorySwap`; `sessions.memory_limit_bytes` giữ bộ nhớ của mức tài nguyên | Học viên và M2 thấy đúng giới hạn của bài; phần cộng thêm chỉ là chi tiết của nơi chạy | Cộng ở tầng phiên: lộ chi tiết gVisor ra API |
| Ghi tệp | Exec `/opt/crucible/bin/tar -x -o -C /` có stdin, ghi luồng tar rồi `CloseWrite`; mã thoát khác 0 là `ProvisionError` | S1: `CopyToContainer` không thấy được dưới gVisor; `-o` của BusyBox tương đương `--no-same-owner` | Ghi từng tệp bằng `sh -c 'cat > ...'`: nhiều exec, phải tự xử lý quyền và thư mục |
| Chạy `setup` | Lớp bọc exec chế độ `setup`: `/bin/sh -e -c "$SETUP" setup </dev/null >>/var/log/crucible/setup.log 2>&1` chạy nền, lớp bọc tự canh thời hạn; khi lỗi, exec thứ hai `tail -c 4096` tệp nhật ký đưa vào `ProvisionError.Detail` | BR-M1.29; S4: dịch vụ nền thừa hưởng bộ mô tả tệp nên không giữ luồng exec | Đọc đầu ra trực tiếp từ exec: bị cắt sau khoảng 2 giây khi có tiến trình nền (S4) |
| Dọn nhóm tiến trình của `CHECK` | Lớp bọc `wrap.go` chạy bằng `/opt/crucible/bin/sh`: nếu chưa là trưởng nhóm thì `exec setsid` chính nó; chạy lệnh ở nền, đọc trạng thái trong `/proc` mỗi 50 ms và gửi `KILL` khi hết hạn (không dùng `timeout` của BusyBox: tiến trình canh giờ của nó tự tách nhóm và sống thêm với dòng lệnh chứa nguyên script); sau khi lệnh kết thúc, gửi `KILL` tới mọi tiến trình trong `/proc` có cùng mã nhóm, trừ chính lớp bọc; thoát với mã của lệnh | BR-M1.30; PID của exec do Docker trả là PID ở máy, không dùng được trong sandbox gVisor | `kill -KILL 0`: giết cả lớp bọc, mất mã thoát; exec thứ hai để dọn: không biết PID của lệnh trong sandbox |
| `invalidCommand` | `ExitCode` 126 hoặc 127 và không quá hạn | BR-M1.30 | — |
| Terminal | Lệnh của exec TTY: có `bash` và `script` thì `exec script -qc "bash -l" /dev/null`; có `bash` thì `bash -l`; còn lại `sh -l` | S1, S4: shell cần PTY tạo trong sandbox; `script` có trong Ubuntu (gói `bsdutils` thiết yếu) | Luôn `bash -l`: không có PTY dưới gVisor |
| Mạng `mirror` | Khi `MIRROR_CONTAINER` khác rỗng: `NetworkCreate` `crucible-net-<sessionId>` (`Internal: true`, nhãn Crucible); bộ chuyển tiếp `crucible-mirror-fwd-<sessionId>` chạy `crucible-relay` của bộ công cụ, nối mạng phiên và `MIRROR_NETWORK` trước khi khởi động; container phiên dùng mạng phiên với `ExtraHosts` `mirror:<IP bộ chuyển tiếp>`. `List`, `Watch` bỏ qua container có nhãn `crucible.dev/role`. `Destroy` đọc nhãn phiên, xóa container, bộ chuyển tiếp và mạng | CR-MOD-M1 mục 3.2; kiểm chứng trên `cr-lab`: gVisor không nhận mạng nối vào sandbox đang chạy, DNS nhúng của Docker không chạy dưới gVisor, `nc` của BusyBox chuyển tiếp chậm; dọn phần mồ côi định kỳ thuộc #23 | Nối máy chủ gói vào mạng từng phiên: không chạy dưới gVisor; máy chủ gói chạy `runc`: lỗ hổng apt-cacher-ng thành đường tới nhân máy và mọi phiên; một mạng chung: các phiên thấy nhau (I4) |
| Dùng máy chủ gói trong môi trường | Phiên `mirror` (khi có `MIRROR_CONTAINER`) nhận thêm tệp `/etc/apt/apt.conf.d/01crucible-mirror` với `Acquire::http::Proxy "http://mirror:3142";`, ghi cùng luồng tar trước `setup` | `apt-get` trong `setup` và terminal dùng được ngay, không phụ thuộc biến môi trường; tác giả bài lab không cần biết địa chỉ máy chủ gói | Đặt `http_proxy` cho exec: terminal và dịch vụ nền không thừa hưởng |
| Image máy chủ gói | `debian:trixie-slim` + `apt-cacher-ng`; `ForceManaged: 1` và `Remap-*` chỉ cho `archive.ubuntu.com`, `security.ubuntu.com`, `deb.debian.org`; `PassThroughPattern` rỗng | `ForceManaged` từ chối URL ngoài kho đã ánh xạ (I11); `PassThroughPattern` rỗng chặn `CONNECT` tới 443 | Squid với danh sách cho phép: cấu hình dài hơn, không lưu đệm gói tốt bằng |
| Kiểm thử hai runtime | Hàm `newDriver` đọc `TEST_SESSION_RUNTIME` (mặc định `runc`); giá trị khác nhau theo runtime (ví dụ đọc `memory.max` trong sandbox) được tách theo runtime trong từng ca | Một bộ ca cho cả hai (SC-003) | Tệp kiểm thử riêng cho gVisor: hai bộ ca dễ lệch nhau |
| CI | Job `runtime` thêm bước cài `runsc` từ kho apt của gVisor, `runsc install`, `systemctl restart docker`, rồi chạy `go test ./internal/driver/...` với `TEST_SESSION_RUNTIME=runsc` sau lượt `runc` | Quyết định ngày 11/12/2026 | Job riêng: phải build lại image, lâu hơn |

## 6. Dữ liệu

Không thay đổi lược đồ. `failureDetail` của phiên `FAILED` nay chứa tối đa 4 KiB cuối của nhật ký `setup` (trường kiểu
chuỗi, hợp đồng không giới hạn độ dài).

## 7. Hợp đồng và phụ thuộc

| Hạng mục | Nội dung |
|---|---|
| API, sự kiện dùng tới | `createSession`, `execInSession` (`invalidCommand`), terminal WebSocket; `runtime.session.failed` (`PROVISION_FAILED`) |
| Thay đổi hợp đồng | Không có |
| Phụ thuộc module khác | Không có. Trong M1: #15 cài khóa SSH, `known_hosts`, chạy `crucible-mirror` trên `cr-lab` (khi chưa có, thử thủ công bằng lệnh trong `images/README.md`); #23 dọn mạng mồ côi; #8 (S3) quyết định dùng chung kết nối SSH |

## 8. Kiểm thử và kiểm chứng

| Mức | Nội dung | Mã tiêu chí |
|---|---|---|
| Đơn vị | Phân tích `DOCKER_HOST` `ssh://` (người dùng, cổng, thiếu máy); `net.Conn` bọc tiến trình với `CloseWrite`, dùng `cat` thay cho `ssh`; sinh lệnh lớp bọc | FR-001 |
| Trình điều khiển, `runc` và `runsc` | Tệp có đúng nội dung, quyền; `setup` `false; echo xong` bị từ chối với nhật ký; `setup` chạy nền `busybox httpd` trả về ngay và `httpd` còn chạy; `setup` quá hạn | BR-M1.29 |
| Trình điều khiển, `runc` và `runsc` | `khong-co-lenh-nay` → 127, `invalidCommand`; `sleep 300 & echo ok` với `CHECK` không còn `sleep`; với `RESTORE` còn `sleep`; lệnh quá hạn vẫn được dọn | BR-M1.30 |
| Trình điều khiển, `runc` và `runsc` | Giới hạn bộ nhớ có cộng chi phí sandbox; runtime của container đúng cấu hình; `New` báo lỗi khi runtime không có | BR-M1.15, FR-003 |
| Trình điều khiển, `runc` và `runsc` | Terminal: `tty` trả `/dev/pts/*`, `stty size` đổi theo `Resize` | FR-008 |
| Trình điều khiển, `runc` | Mạng `mirror` với container giả tên `mirror` chạy `busybox httpd`: phiên tới được `mirror`, hai phiên không tới được nhau, mạng bị xóa khi hủy | FR-009, I4 |
| Ca có sẵn | D3, D4, D8, D10, D11, BR-M1.31 chạy lại trên `runsc` | AC-C2.4 |
| Thủ công trên `cr-lab` | `runtime-api` trên `cr-server` với `DOCKER_HOST=ssh://crucible@cr-lab`, `SESSION_RUNTIME=runsc`: chạy bốn bài mẫu, đo thời gian tới `READY` 10 lần; I5, I6, I9, I11, I13; `apt-get install` qua `crucible-mirror` | SC-001, SC-002, SC-004 |
