# Kế hoạch: Bộ kiểm thử cách ly I1–I13

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `spec.md` (010-kiem-thu-cach-ly) |
| Ngày lập | 16/12/2026 |

## 1. Thiết kế

- Gói `services/runtime/internal/isolation`, tệp `isolation_test.go` với `//go:build isolation`; không ảnh hưởng
  `go test ./...` thường.
- `docker.New` với cùng tùy chọn như `runtime-api` trên môi trường chuẩn (`SandboxOverhead` 80 MiB, máy chủ gói theo
  biến môi trường). Phiên dựng bằng `Provision` (mức small, 1 CPU); hành vi thử chạy bằng exec `RESTORE`: root, shell và
  `PATH` của image, như học viên trên terminal.
- Phép thử kết nối: `timeout 3 bash -c 'echo > /dev/tcp/<địa chỉ>/<cổng>'`, in `MO <đích>` khi kết nối được. Có kiểm thử
  đối chứng mở cổng trong môi trường để chứng minh phép thử phát hiện được cổng mở; I4/I13 đối chứng thêm bằng kết nối
  được phép tới `mirror:3142`.
- Cấu hình máy phiên: `docker run` không khai báo runtime rồi `docker inspect`, `/proc/self/status`, `df -k /`,
  `docker network inspect bridge`.

## 2. Thực thi

| Nơi | Lệnh |
|---|---|
| `cr-lab` | `DOCKER_HOST=ssh://crucible@10.77.0.11 TEST_SESSION_RUNTIME=runsc ISOLATION_LAB_HOST=1 ISOLATION_SERVER_ADDR=10.77.0.10 ISOLATION_MIRROR_CONTAINER=crucible-mirror go test -tags isolation -v ./internal/isolation/` |
| CI | Bước gVisor của job `runtime`: `go test -tags isolation ./internal/isolation/` (mục cần hạ tầng thật bỏ qua) |
| Máy phát triển | `TEST_SESSION_RUNTIME=runc go test -tags isolation ./internal/isolation/` |
