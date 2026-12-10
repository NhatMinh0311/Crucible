# Danh sách việc: Phiên chạy bằng gVisor trên máy phiên

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/005-runtime-gvisor/spec.md` |
| Kế hoạch | `specs/005-runtime-gvisor/plan.md` |

## Giai đoạn 1: Chuẩn bị

- [ ] T001 Thêm `SESSION_RUNTIME`, `SANDBOX_OVERHEAD_MEMORY`, `MIRROR_CONTAINER` vào `internal/config/config.go`, truyền qua `docker.Options` trong `cmd/runtime-api/main.go` — Kiểm chứng: `go build ./...`, giá trị mặc định khớp CR-MOD-M1 mục 12
- [ ] T002 Kiểm thử trình điều khiển chọn runtime theo `TEST_SESSION_RUNTIME` trong `internal/driver/docker/docker_test.go` — Kiểm chứng: bộ ca hiện có đạt với `runc`

## Giai đoạn 2: Nền tảng dùng chung

- [ ] T003 Exec có stdin và `CloseWrite` trong hàm `run` của `internal/driver/docker/docker.go` — Kiểm chứng: ca hiện có đạt

## Giai đoạn 3: US1 — Phiên chạy trong gVisor trên máy phiên (P1)

- [ ] T004 [P] [US1] Kiểm thử phân tích `DOCKER_HOST` `ssh://` và kết nối bọc tiến trình trong `internal/driver/docker/ssh_test.go` — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T005 [US1] Hiện thực kết nối SSH trong `internal/driver/docker/ssh.go`, dùng trong `docker.New` — Kiểm chứng: T004 đạt; `DOCKER_HOST=ssh://<máy thử>` liệt kê được container
- [ ] T006 [US1] Kiểm thử BR-M1.15 (runtime của container, `New` báo lỗi khi runtime không có) và giới hạn bộ nhớ cộng chi phí sandbox — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T007 [US1] Hiện thực runtime, kiểm tra `Info().Runtimes`, chi phí sandbox trong `docker.go` — Kiểm chứng: T006 đạt với `runc` và `runsc`

## Giai đoạn 4: US2 — Môi trường được dựng đúng dưới gVisor (P1)

- [ ] T008 [P] [US2] Kiểm thử BR-M1.29: tệp và quyền, `setup` `false; echo xong`, `setup` chạy nền `httpd`, `setup` quá hạn; sửa ca D10 theo nội dung nhật ký — Kiểm chứng: thất bại với `runsc` trước khi hiện thực
- [ ] T009 [US2] Ghi tệp bằng exec `tar` thay cho `CopyToContainer` trong `docker.go` — Kiểm chứng: ca tệp của T008 đạt với `runsc`
- [ ] T010 [US2] Lớp bọc `setup` và đọc 4 KiB nhật ký trong `internal/driver/docker/wrap.go`, `docker.go` — Kiểm chứng: T008 đạt với `runc` và `runsc`

## Giai đoạn 5: US3 — Lệnh kiểm tra dọn tiến trình, báo lệnh không chạy được (P1)

- [ ] T011 [P] [US3] Kiểm thử BR-M1.30: 127 và `invalidCommand`; `CHECK` không để lại `sleep`; `RESTORE` giữ `sleep`; lệnh quá hạn vẫn được dọn — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T012 [US3] Thêm `InvalidCommand` vào `driver.ExecResult`, trả trong `internal/httpapi/server.go` — Kiểm chứng: ca 127 của T011 đạt; kiểm thử API hiện có đạt
- [ ] T013 [US3] Lớp bọc nhóm tiến trình cho `CHECK` trong `wrap.go` — Kiểm chứng: T011 đạt với `runc` và `runsc`

## Giai đoạn 6: US4 — Terminal hoạt động trong sandbox (P2)

- [ ] T014 [P] [US4] Kiểm thử terminal: `tty` trả `/dev/pts/*`, `stty size` theo `Resize` — Kiểm chứng: thất bại với `runsc` trước khi hiện thực
- [ ] T015 [US4] Lệnh shell qua `script -qc` trong `Attach` của `docker.go` — Kiểm chứng: T014 đạt với `runc` và `runsc`

## Giai đoạn 7: US5 — Phiên `network: mirror` chỉ tới được máy chủ gói (P2)

- [ ] T016 [P] [US5] Image `images/crucible-mirror` (`Dockerfile`, `acng.conf`) và mục tương ứng trong `images/README.md` — Kiểm chứng: chạy image, `apt-get update` qua proxy đạt; tải `http://example.com` và `CONNECT` cổng 443 bị từ chối
- [ ] T017 [P] [US5] Kiểm thử mạng `mirror` với container giả tên `mirror`: tới được `mirror`, có tệp cấu hình apt, hai phiên không thấy nhau, mạng bị xóa khi hủy — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T018 [US5] Hiện thực `internal/driver/docker/network.go`, dọn mạng trong `Destroy` và khi `Provision` lỗi — Kiểm chứng: T017 đạt

## Giai đoạn cuối: Hoàn thiện

- [ ] T019 Job `runtime` của `.github/workflows/ci.yml` cài gVisor và chạy kiểm thử trình điều khiển với `TEST_SESSION_RUNTIME=runsc` — Kiểm chứng: CI đạt trên pull request
- [ ] T020 Cập nhật `docs/modules/m1-runtime.md`: sửa BR-M1.29 (quá hạn là `PROVISION_FAILED`), mục 3.2 (tệp cấu hình apt), 5.3 (lớp bọc `setup`), 6 (lệnh shell), 12 (biến mới nếu thiếu); lịch sử thay đổi — Kiểm chứng: đọc lại, khớp mã
- [ ] T021 Kiểm chứng thủ công trên `cr-lab` theo plan mục 8, ghi kết quả vào mục Kết quả — Kiểm chứng: SC-001, SC-002, SC-004
- [ ] T022 Chạy kiểm tra cục bộ theo CONTRIBUTING mục 2.4 (`gofmt`, `go vet`, `staticcheck`, `go test -race`) và ghi CR-DOC-08 — Kiểm chứng: đạt

## Phụ thuộc và thứ tự

- T001–T003 xong trước các giai đoạn sau.
- US1 trước US2: kiểm thử với `runsc` cần runtime được cấu hình.
- US3, US4 làm sau US2 (cùng sửa `docker.go`, `wrap.go`), US5 làm cuối.
- T021 cần `cr-lab` và `cr-server` đang chạy; `crucible-mirror` được chạy thủ công cho tới khi có #15.

## Kết quả

Ghi sau khi hoàn thành.
