# Image

| Thư mục | Image | Nội dung |
|---|---|---|
| `crucible-tools/` | `ghcr.io/crucible-project/crucible/tools:1.0.0` | BusyBox, curl, jq liên kết tĩnh trong `/opt/crucible/bin`; gắn chỉ đọc vào môi trường cho lệnh kiểm tra (ADR-0011) |
| `crucible-mirror/` | `ghcr.io/crucible-project/crucible/mirror:1.0.0` | Máy chủ gói nội bộ (apt-cacher-ng) cho phiên `network: mirror`: chỉ phục vụ kho Ubuntu, Debian khai báo trong `acng.conf`, từ chối địa chỉ khác và `CONNECT` (CR-MOD-M1 mục 3.2; CR-DOC-05 I11) |
| `lab-ubuntu-nginx/` | `ghcr.io/crucible-project/crucible-labs/ubuntu-nginx:1.1.0` | Image nền bài lab: Ubuntu 24.04, nginx, BusyBox, công cụ quản trị; PID 1 là `tini` chạy `sleep infinity` |

Build trên máy phát triển (`runtime-api` dùng đúng các tên này):

```bash
docker build -t ghcr.io/crucible-project/crucible/tools:1.0.0 images/crucible-tools
docker build -t ghcr.io/crucible-project/crucible-labs/ubuntu-nginx:1.1.0 images/lab-ubuntu-nginx
docker build -t ghcr.io/crucible-project/crucible/mirror:1.0.0 images/crucible-mirror
```

Trên máy phiên, máy chủ gói chạy thường trực trong gVisor, nối mạng `bridge` để tải gói từ kho gốc; `runtime-api` nối nó
vào mạng riêng của từng phiên `mirror` với bí danh `mirror` (`MIRROR_CONTAINER=crucible-mirror`). Cho tới khi có script
dựng máy (#15), chạy thủ công:

```bash
docker run -d --name crucible-mirror --runtime runsc --restart unless-stopped \
  --label crucible.dev/component=mirror ghcr.io/crucible-project/crucible/mirror:1.0.0
```

Phiên bản phần mềm bên ngoài và mã băm được ghim trong `Dockerfile`; nâng phiên bản bằng cách sửa đồng thời số phiên bản
và mã băm, rồi tăng thẻ của image.
