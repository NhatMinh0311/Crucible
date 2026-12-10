# Danh sách việc: Phiên chạy bằng gVisor trên máy phiên

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/005-runtime-gvisor/spec.md` |
| Kế hoạch | `specs/005-runtime-gvisor/plan.md` |

## Giai đoạn 1: Chuẩn bị

- [x] T001 Thêm `SESSION_RUNTIME`, `SANDBOX_OVERHEAD_MEMORY`, `MIRROR_CONTAINER` vào `internal/config/config.go`, truyền qua `docker.Options` trong `cmd/runtime-api/main.go` — Kiểm chứng: `go build ./...`, giá trị mặc định khớp CR-MOD-M1 mục 12
- [x] T002 Kiểm thử trình điều khiển chọn runtime theo `TEST_SESSION_RUNTIME` trong `internal/driver/docker/docker_test.go` — Kiểm chứng: bộ ca hiện có đạt với `runc`

## Giai đoạn 2: Nền tảng dùng chung

- [x] T003 Exec có stdin và `CloseWrite` trong hàm `run` của `internal/driver/docker/docker.go` — Kiểm chứng: ca hiện có đạt

## Giai đoạn 3: US1 — Phiên chạy trong gVisor trên máy phiên (P1)

- [x] T004 [P] [US1] Kiểm thử phân tích `DOCKER_HOST` `ssh://` và kết nối bọc tiến trình trong `internal/driver/docker/ssh_test.go` — Kiểm chứng: thất bại trước khi hiện thực
- [x] T005 [US1] Hiện thực kết nối SSH trong `internal/driver/docker/ssh.go`, dùng trong `docker.New` — Kiểm chứng: T004 đạt; `DOCKER_HOST=ssh://<máy thử>` liệt kê được container
- [x] T006 [US1] Kiểm thử BR-M1.15 (runtime của container, `New` báo lỗi khi runtime không có) và giới hạn bộ nhớ cộng chi phí sandbox — Kiểm chứng: thất bại trước khi hiện thực
- [x] T007 [US1] Hiện thực runtime, kiểm tra `Info().Runtimes`, chi phí sandbox trong `docker.go` — Kiểm chứng: T006 đạt với `runc` và `runsc`

## Giai đoạn 4: US2 — Môi trường được dựng đúng dưới gVisor (P1)

- [x] T008 [P] [US2] Kiểm thử BR-M1.29: tệp và quyền, `setup` `false; echo xong`, `setup` chạy nền `httpd`, `setup` quá hạn; sửa ca D10 theo nội dung nhật ký — Kiểm chứng: thất bại với `runsc` trước khi hiện thực
- [x] T009 [US2] Ghi tệp bằng exec `tar` thay cho `CopyToContainer` trong `docker.go` — Kiểm chứng: ca tệp của T008 đạt với `runsc`
- [x] T010 [US2] Lớp bọc `setup` và đọc 4 KiB nhật ký trong `internal/driver/docker/wrap.go`, `docker.go` — Kiểm chứng: T008 đạt với `runc` và `runsc`

## Giai đoạn 5: US3 — Lệnh kiểm tra dọn tiến trình, báo lệnh không chạy được (P1)

- [x] T011 [P] [US3] Kiểm thử BR-M1.30: 127 và `invalidCommand`; `CHECK` không để lại `sleep`; `RESTORE` giữ `sleep`; lệnh quá hạn vẫn được dọn — Kiểm chứng: thất bại trước khi hiện thực
- [x] T012 [US3] Thêm `InvalidCommand` vào `driver.ExecResult`, trả trong `internal/httpapi/server.go` — Kiểm chứng: ca 127 của T011 đạt; kiểm thử API hiện có đạt
- [x] T013 [US3] Lớp bọc nhóm tiến trình cho `CHECK` trong `wrap.go` — Kiểm chứng: T011 đạt với `runc` và `runsc`

## Giai đoạn 6: US4 — Terminal hoạt động trong sandbox (P2)

- [x] T014 [P] [US4] Kiểm thử terminal: `tty` trả `/dev/pts/*`, `stty size` theo `Resize` — Kiểm chứng: thất bại với `runsc` trước khi hiện thực
- [x] T015 [US4] Lệnh shell qua `script -qc` trong `Attach` của `docker.go` — Kiểm chứng: T014 đạt với `runc` và `runsc`

## Giai đoạn 7: US5 — Phiên `network: mirror` chỉ tới được máy chủ gói (P2)

- [x] T016 [P] [US5] Image `images/crucible-mirror` (`Dockerfile`, `acng.conf`) và mục tương ứng trong `images/README.md` — Kiểm chứng: chạy image, `apt-get update` qua proxy đạt; tải `http://example.com` và `CONNECT` cổng 443 bị từ chối
- [x] T017 [P] [US5] Kiểm thử mạng `mirror` với container giả tên `mirror`: tới được `mirror`, có tệp cấu hình apt, hai phiên không thấy nhau, mạng bị xóa khi hủy — Kiểm chứng: thất bại trước khi hiện thực
- [x] T018 [US5] Hiện thực `internal/driver/docker/network.go`, dọn mạng trong `Destroy` và khi `Provision` lỗi — Kiểm chứng: T017 đạt

## Giai đoạn cuối: Hoàn thiện

- [x] T019 Job `runtime` của `.github/workflows/ci.yml` cài gVisor và chạy kiểm thử trình điều khiển với `TEST_SESSION_RUNTIME=runsc` — Kiểm chứng: CI đạt trên pull request
- [x] T020 Cập nhật `docs/modules/m1-runtime.md`: sửa BR-M1.29 (quá hạn là `PROVISION_FAILED`), mục 3.2 (tệp cấu hình apt), 5.3 (lớp bọc `setup`), 6 (lệnh shell), 12 (biến mới nếu thiếu); lịch sử thay đổi — Kiểm chứng: đọc lại, khớp mã
- [x] T021 Kiểm chứng thủ công trên `cr-lab` theo plan mục 8, ghi kết quả vào mục Kết quả — Kiểm chứng: SC-001, SC-002, SC-004
- [x] T022 Chạy kiểm tra cục bộ theo CONTRIBUTING mục 2.4 (`gofmt`, `go vet`, `staticcheck`, `go test -race`) và ghi CR-DOC-08 — Kiểm chứng: đạt

## Phụ thuộc và thứ tự

- T001–T003 xong trước các giai đoạn sau.
- US1 trước US2: kiểm thử với `runsc` cần runtime được cấu hình.
- US3, US4 làm sau US2 (cùng sửa `docker.go`, `wrap.go`), US5 làm cuối.
- T021 cần `cr-lab` đang chạy; `crucible-mirror` được chạy thủ công cho tới khi có #15.

## Kết quả

Kiểm chứng trên máy phát triển với `runc` (11/12/2026):

- `gofmt`, `go vet`, `staticcheck` đạt; `go test -race ./...` đạt cả 7 gói, chạy lại ba lần liên tiếp không lỗi.
- Gói `internal/driver/docker` và `internal/config`: 38 kiểm thử và kiểm thử con đạt, gồm `TestSSHDialStdio`,
  `TestRuntimeAndSandboxOverhead`, `TestSetup`, `TestExecCleanup`, `TestMirrorNetwork` mới thêm.
- Image `crucible-mirror`: `apt-get update` và cài gói qua proxy đạt; `http://example.com` trả 403; `CONNECT` tới 443
  bị từ chối.

Sai khác so với kế hoạch:

- Ca D10 chập chờn có từ trước là do `runtime-api` trong kiểm thử e2e đối soát (BR-M1.12) và xóa container của kiểm
  thử trình điều khiển chạy song song; thêm khóa tệp `testenv.LockSessionContainers` dùng trong `TestMain` của hai gói.
- Kiểm thử SSH đi trọn đường bằng lệnh `ssh` giả chạy `docker system dial-stdio` tại máy, thay cho kết nối giả bằng `cat`
  trong kế hoạch (vẫn giữ kiểm thử đơn vị với `cat`).
- Kịch bản US4.2 (image không có `bash`) chưa có kiểm thử tự động: image bài lab duy nhất có `bash`.
- CR-DOC-03 mục 4.7 ghi `setup` bị hủy khi hết `PROVISION_TIMEOUT`; mã dùng `SETUP_TIMEOUT` như đặc tả 001. Sửa câu
  chữ trong cùng pull request (CR-DOC-03 1.6), không đổi API hay sự kiện.
- T021 làm ngay trên `cr-lab` (không chờ #15): chạy từ máy quản trị bằng khóa `runtime-api` (tài khoản `crucible`, chỉ
  cho `docker system dial-stdio`), đúng đường kết nối của môi trường chuẩn. Kiểm chứng tìm ra bốn khác biệt của gVisor
  và một lỗi có từ trước, đã sửa trong cùng nhánh:
  1. Trong sandbox không có `/sys/fs/cgroup/*.max`: kiểm thử D3 đọc giới hạn qua `docker inspect` khi chạy `runsc`.
  2. DNS nhúng của Docker không chạy: tên `mirror` ghi vào `/etc/hosts` (`ExtraHosts`); máy chủ gói gắn resolver của máy.
  3. Mạng nối vào sandbox đang chạy không xuất hiện: phiên `mirror` dùng bộ chuyển tiếp riêng (quyết định ngày 11/12).
  4. `nc` của BusyBox chuyển tiếp chậm khi máy chủ gói đang tải từ kho gốc (134 giây so với 13 giây): thêm
     `crucible-relay` vào image bộ công cụ 1.1.0; máy chủ gói chỉ kết nối IPv4.
  5. `timeout` của BusyBox để lại tiến trình canh giờ mang nguyên script: thay bằng lớp bọc exec tự canh thời hạn.

Kiểm chứng trên `cr-lab` với `runsc`, gVisor release-20261019.0, qua `DOCKER_HOST=ssh://crucible@10.77.0.11` (11/12/2026):

- Kiểm thử trình điều khiển: mọi ca đạt (`TestSSHDialStdio` bỏ qua vì cả gói đã chạy qua SSH thật).
- SC-001: 4 bài mẫu × 5 seed qua đủ điều kiện kiểm thử xuất bản (CR-DOC-03 mục 4.5) bằng trình điều khiển, biến thể
  kết xuất bằng công cụ của S4.
- SC-002: dựng môi trường ở mức trình điều khiển mất 0,9–3,4 giây với 20 biến thể (chưa gồm hàng đợi và API).
- SC-004: I5 (ra Internet), I11 (địa chỉ ngoài kho, `CONNECT` 443), I13 (cổng 22, 9100, 3142 của `cr-lab` qua gateway)
  đều thất bại như mong đợi; I6 thấy nhân gVisor; I9 qua kiểm thử BR-M1.15. Phiên `mirror` cài `cowsay` trong `setup`
  qua máy chủ gói thật mất 17 giây.

Còn lại: lượt kiểm thử với `runsc` trong CI; chạy `runtime-api` trên `cr-server` (phụ thuộc #15, #16).
