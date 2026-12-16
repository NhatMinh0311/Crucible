# Image

| Thư mục | Image | Nội dung |
|---|---|---|
| `crucible-tools/` | `ghcr.io/nhatminh0311/crucible/tools:1.2.0` | BusyBox, curl, jq liên kết tĩnh trong `/opt/crucible/bin`; gắn chỉ đọc vào môi trường cho lệnh kiểm tra (ADR-0011). Từ 1.1.0 có thêm `crucible-relay` (mã nguồn tại `relay/`) cho bộ chuyển tiếp của phiên `mirror` |
| `crucible-mirror/` | `ghcr.io/nhatminh0311/crucible/mirror:1.0.0` | Máy chủ gói nội bộ (apt-cacher-ng) cho phiên `network: mirror`: chỉ phục vụ kho Ubuntu, Debian khai báo trong `acng.conf`, từ chối địa chỉ khác và `CONNECT` (CR-MOD-M1 mục 3.2; CR-DOC-05 I11) |
| `crucible-backup/` | `ghcr.io/nhatminh0311/crucible/backup:1.0.0` | Dịch vụ `backup` của `cr-server`: `pg_dump -Fc` mỗi giờ cho từng CSDL lên SeaweedFS (bucket `backups`), giữ 48 bản theo giờ và 14 bản theo ngày, ghi `crucible_backup_last_success_timestamp` cho textfile collector của node-exporter (CR-DOC-04 mục 8; spec 011) |
| `lab-ubuntu-nginx/` | `ghcr.io/nhatminh0311/crucible-labs/ubuntu-nginx:1.1.0` | Image nền bài lab: Ubuntu 24.04, nginx, BusyBox, công cụ quản trị; PID 1 là `tini` chạy `sleep infinity` |

Phiên bản của mỗi image nằm trong tệp `VERSION` của thư mục. Khi merge vào `main`, workflow `images.yml` build, quét và
đẩy image lên GHCR nếu tag chưa có; tag đã đẩy không bị ghi đè, đổi nội dung image thì tăng `VERSION` cùng các giá trị
mặc định tham chiếu tới nó (`TOOLS_IMAGE`, ví dụ trong `contracts/lab-spec/examples/`).

Build trên máy phát triển (`runtime-api` dùng đúng các tên này):

```bash
docker build -t ghcr.io/nhatminh0311/crucible/tools:1.2.0 images/crucible-tools
docker build -t ghcr.io/nhatminh0311/crucible-labs/ubuntu-nginx:1.1.0 images/lab-ubuntu-nginx
docker build -t ghcr.io/nhatminh0311/crucible/mirror:1.0.0 images/crucible-mirror
```

Trên máy phiên, máy chủ gói chạy thường trực trong gVisor, nối mạng `bridge` để tải gói từ kho gốc và mạng `internal`
`crucible-mirror-net` để nhận kết nối từ bộ chuyển tiếp của từng phiên `mirror` (`MIRROR_CONTAINER`, `MIRROR_NETWORK`;
CR-MOD-M1 mục 3.2). gVisor chỉ thấy các mạng có lúc khởi động và không dùng được DNS nhúng của Docker, nên phải nối đủ hai
mạng trước khi khởi động và gắn resolver của máy. Cho tới khi có script dựng máy (#15), chạy thủ công:

```bash
docker network create --internal --label crucible.dev/component=mirror crucible-mirror-net
docker create --name crucible-mirror --runtime runsc --restart unless-stopped --label crucible.dev/component=mirror \
  --network bridge -v /run/systemd/resolve/resolv.conf:/etc/resolv.conf:ro ghcr.io/nhatminh0311/crucible/mirror:1.0.0
docker network connect crucible-mirror-net crucible-mirror
docker start crucible-mirror
```

Phiên bản phần mềm bên ngoài và mã băm được ghim trong `Dockerfile`; nâng phiên bản bằng cách sửa đồng thời số phiên bản
và mã băm, rồi tăng thẻ của image.
