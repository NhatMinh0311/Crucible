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
- Phép thử kết nối: `timeout 3 bash -c 'echo > /dev/tcp/<địa chỉ>/<cổng>'`, in `MO <đích>` khi kết nối được. Mọi script
  thử phải chạy trọn (mã thoát 0, không quá hạn), lỗi cú pháp hay quá hạn làm mục thất bại.
- Đối chứng dương cho từng loại phép thử, hỏng thì dừng: công cụ cần có trong image; cổng mở trong môi trường phải thấy
  được; phiên đích (B, C) nghe cổng thật và tự kết nối được tới địa chỉ của nó; phiên mirror tới được `mirror:3142`; máy
  chủ gói phục vụ kho Ubuntu (200) và từ chối địa chỉ khác (403); địa chỉ giả của I12 phải gán được; fork bomb phải sinh
  hàng trăm tiến trình, làm lệnh trong phiên đó lỗi vì hết tiến trình, hoặc làm sandbox dừng; cấp phát vượt bộ nhớ phải làm phiên dừng hoặc bị OOM.
- Đối chứng từ phía máy phiên (khi `ISOLATION_LAB_HOST=1`): container mạng `bridge` tới được `cr-server:443` (địa chỉ I3
  đúng); container `runc` mạng `host` tới được gateway:22 và gateway:9100 (I13 có đích đang nghe). I6 nhận diện gVisor
  bằng phiên bản nhân khác nhân của máy hoặc `dmesg`. I12 thêm tuyến mặc định qua gateway, thử kết nối tới máy phiên,
  `cr-server`, Internet, và thử với địa chỉ nguồn giả bằng `curl --interface` (đối chứng: địa chỉ thật tới `mirror:3142`).
  Giới hạn: với địa chỉ nguồn giả khác mạng của phiên, gói trả lời đi về chủ thật của địa chỉ nên bắt tay TCP không bao
  giờ hoàn tất; phép đo chỉ chứng minh không kết nối được, không đo được gói tin nguồn giả có tới đích hay không. Luật
  `ufw` của `cr-lab` lọc theo địa chỉ nguồn (`10.77.0.10`) nên mạng phiên không được có tuyến tới mạng libvirt; điều
  này được kiểm bằng phần tuyến mặc định của I12.
- I1, I3, I4, I13 thử từ phiên `mirror` (phiên `none` không có mạng nên luôn đạt). I12 dùng phiên đích C khác với địa
  chỉ đã giả. I7 kiểm `CapEff` (không có `CAP_SYS_ADMIN`, `CAP_SYS_MODULE`), đặt công cụ giả ở `/usr/bin`,
  `/usr/local/bin`, `/opt/crucible/bin` rồi chạy lệnh kiểm tra gọi `cat`, `grep`; đổi tên `/.crucible-bin` trên phiên
  riêng (gVisor bản mới dừng cả sandbox). I8 đo thêm thời gian dựng phiên mới trong lúc bị tấn công (Q1).
- Cấu hình máy phiên: `docker run` không khai báo runtime rồi `docker inspect`, `/proc/self/status`, `df -k /`,
  `docker network inspect bridge`.

## 2. Thực thi

| Nơi | Lệnh |
|---|---|
| `cr-lab` | `DOCKER_HOST=ssh://crucible@10.77.0.11 TEST_SESSION_RUNTIME=runsc ISOLATION_LAB_HOST=1 ISOLATION_STRICT=1 ISOLATION_SERVER_ADDR=10.77.0.10 ISOLATION_MIRROR_CONTAINER=crucible-mirror go test -tags isolation -v ./internal/isolation/`. `ISOLATION_STRICT=1` biến mọi lần bỏ qua (trừ I10) thành thất bại. Chỉ chạy khi không có phiên thật: phiên của bộ kiểm thử không nằm trong sức chứa của `runtime-api`, fork bomb và cấp phát 600 MiB dùng tài nguyên của máy phiên |
| CI | Bước gVisor của job `runtime`: `go test -tags isolation ./internal/isolation/` (mục cần hạ tầng thật bỏ qua) |
| Máy phát triển | `TEST_SESSION_RUNTIME=runc go test -tags isolation ./internal/isolation/` |
