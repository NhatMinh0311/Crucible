# Kế hoạch: Triển khai lên môi trường chuẩn

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/008-trien-khai/spec.md` |
| Module | Hạ tầng, nền tảng |
| Ngày lập | 16/12/2026 |

## 1. Tóm tắt

Thêm thư mục `deploy/` (Compose, Caddy, Keycloak, PostgreSQL, script triển khai và kiểm tra), một workflow CI build và
đẩy image lên GHCR, image `web`, và hoàn thiện `infra/` (Tailscale, máy chủ gói tự chạy lại, kích thước máy ảo). Đổi
tên image sang `ghcr.io/nhatminh0311`. Thay đổi mã của M1 chỉ gồm giá trị mặc định và image có SSH; M2, M3 chỉ cấu hình
qua biến môi trường. Hợp đồng chỉ đổi ví dụ trong `contracts/lab-spec/examples/` (pull request riêng).

## 2. Bối cảnh kỹ thuật

| Mục | Giá trị |
|---|---|
| Công cụ | Docker Compose v2, Caddy 2, Keycloak 26.8.1, PostgreSQL 18.6, RabbitMQ 4.3.6, SeaweedFS 4.48 (cùng phiên bản `dev/compose.yaml`) |
| CI | GitHub Actions, `docker/build-push-action`, `aquasecurity/trivy-action`, quyền `packages: write` với `GITHUB_TOKEN` |
| Máy đích | `cr-server` 10.77.0.10 (Ubuntu 24.04, Docker Engine), `cr-lab` 10.77.0.11 (Docker Engine, runsc) |
| Kiểm chứng | Chạy thật trên hai máy ảo của máy vật lý; không có kiểm thử tự động cho script ngoài `bash -n`, `shellcheck`, `docker compose config` trong CI |

## 3. Kiểm tra theo hiến pháp

| Nguyên tắc | Đạt | Ghi chú |
|---|---|---|
| I. Yêu cầu dẫn từ tài liệu đã duyệt; không còn điểm chưa làm rõ | Có | Bốn điểm đã làm rõ ngày 16/12/2026 |
| II. Hợp đồng: không đổi, hoặc thay đổi được tách thành pull request riêng | Có | Chỉ ví dụ bài lab đổi tên image, đi pull request riêng |
| III. Mỗi `AC-*`, `BR-*` được hiện thực có kiểm thử mang mã | Không áp dụng | Đặc tả hạ tầng không hiện thực `AC-*`; tiêu chí thành công đo bằng chạy thật (spec mục 5) |
| IV. Chỉ sửa mã trong phạm vi; phụ thuộc module khác ghi ở mục 7 | Có | Mã M1 (giá trị mặc định, Dockerfile), `web/src/shell` (địa chỉ Keycloak) thuộc trưởng nhóm; M2, M3 không sửa mã |
| V. Bí mật, log, migration, metric theo quy định | Có | Bí mật chỉ ở `/opt/crucible`; không có migration |

## 4. Cấu trúc

```text
deploy/
├── compose.yaml                 Dự án crucible, chín dịch vụ
├── .env.example                 Mọi biến, không có giá trị bí mật thật
├── caddy/Caddyfile              crucible.local, tls internal, định tuyến
├── keycloak/realm-crucible.json Mẫu realm, secret và địa chỉ dạng ${BIẾN}, được envsubst khi triển khai
├── postgres/00-databases.sh     Như dev/postgres
├── seaweedfs/s3.json           Mẫu tài khoản S3, được envsubst khi triển khai
├── ssh/config                   Host cr-lab cho runtime-api
├── deploy.sh                    Chạy trên cr-server
└── smoke.sh                     Kiểm tra sau triển khai
infra/
├── push-deploy.sh               Mới: chạy trên máy quản trị, đưa deploy/ của commit lên cr-server rồi gọi deploy.sh
├── create-vms.sh                Mặc định bộ nhớ; TAILSCALE_AUTHKEY
└── cloud-init/
    ├── cr-server.yaml           Tailscale, jq
    └── cr-lab.yaml              Dọn tệp filestore cũ trước Docker; dịch vụ crucible-mirror
web/
├── Dockerfile                   Mới: build Vite, phục vụ bằng Caddy
└── src/shell/auth/oidc.ts       Mặc định <origin>/auth/realms/crucible
services/runtime/Dockerfile      Nền alpine có openssh-client, người dùng không phải root
.github/workflows/images.yml     Mới
```

## 5. Thiết kế

### 5.1. Định tuyến và địa chỉ

| Đường dẫn công khai | Đích nội bộ | Ghi chú |
|---|---|---|
| `/auth/*` | `keycloak:8080` | Keycloak đặt `KC_HTTP_RELATIVE_PATH=/auth`, `KC_HOSTNAME=https://crucible.local/auth`, `KC_PROXY_HEADERS=xforwarded`, `KC_HTTP_ENABLED=true` |
| `/api/runtime/*` | `runtime-api:8081` | `handle_path` bỏ tiền tố; gồm WebSocket `/v1/terminal` |
| `/api/content/*` | `content-service:8082` | |
| `/api/learning/*` | `learning-service:8083` | |
| còn lại | `web:80` | Ứng dụng một trang |

Token được phát qua mạng nội bộ vẫn mang `iss` công khai vì `KC_HOSTNAME` cố định. Dịch vụ không gọi địa chỉ công khai từ
bên trong (Caddy dùng CA nội bộ, Java và Go không tin CA này):

| Dịch vụ | Biến |
|---|---|
| `runtime-api` | `OIDC_ISSUER=https://crucible.local/auth/realms/crucible`, `OIDC_JWKS_URL=http://keycloak:8080/auth/realms/crucible/protocol/openid-connect/certs` |
| M2, M3 | `OIDC_ISSUER` như trên; `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWK_SET_URI` và `SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_KEYCLOAK_TOKEN_URI` trỏ tới `keycloak:8080` |

Nếu M2, M3 vẫn gọi `issuer-uri` lúc khởi động dù có `jwk-set-uri`, báo chủ module (spec mục 7).

### 5.2. Image

| Image | Nguồn | Tag |
|---|---|---|
| `crucible/runtime-api` | `services/runtime/Dockerfile` | `main-<sha7>` |
| `crucible/content-service`, `crucible/learning-service` | `services/<m>/Dockerfile`, ngữ cảnh gốc kho mã | `main-<sha7>` |
| `crucible/web` | `web/Dockerfile`, ngữ cảnh gốc kho mã (cần `contracts/`, `services/learning/api/`) | `main-<sha7>` |
| `crucible/tools`, `crucible/mirror`, `crucible-labs/ubuntu-nginx` | `images/` | Phiên bản trong `images/README.md`; chỉ đẩy khi thư mục đổi, không ghi đè tag đã có |

`runtime-api` đổi nền từ distroless sang `alpine:3.22` có `openssh-client`, vì thư viện Docker gọi lệnh `ssh` khi
`DOCKER_HOST=ssh://`. Chạy bằng người dùng `app` (uid 10001). `deploy.sh` chép khóa vào `/opt/crucible/secrets/ssh/`
với chủ sở hữu 10001, quyền 600. `dev/compose.yaml` vẫn chạy được (ghi đè `user: root` vì cần socket Docker).

### 5.3. Triển khai

```text
máy quản trị: infra/push-deploy.sh main-abc1234
  └─ git archive abc1234 deploy | ssh ops@cr-server tar -x -C /opt/crucible
  └─ ssh ops@cr-server /opt/crucible/deploy.sh main-abc1234
cr-server: deploy.sh
  1. Kiểm tra .env đủ biến bắt buộc; envsubst realm vào /opt/crucible/secrets/realm-crucible.json
  2. Ghi IMAGE_TAG; docker compose pull (lỗi → dừng, chưa đổi gì)
  3. docker compose up -d --wait --remove-orphans
  4. smoke.sh; ghi deploy.log; thất bại → in tag thành công gần nhất
```

### 5.4. Máy phiên

- `crucible-mirror` chạy bằng một dịch vụ systemd trên `cr-lab` do cloud-init cài: `ExecStartPre` xóa container cũ,
  `ExecStart` chạy `docker run --rm` với image ghi trong `/etc/crucible/mirror.env`. Container được tạo mới mỗi lần máy
  khởi động nên không còn lỗi tệp filestore cũ. Cache của apt-cacher-ng nằm trong volume nên không mất.
- Thêm `crucible-gvisor-cleanup.service` chạy trước Docker, xóa tệp `.gvisor.filestore.*` còn sót trong
  `/var/lib/docker/rootfs/overlayfs/`, cho các container khác có chính sách khởi động lại.
- Đổi image của máy chủ gói: quản trị viên sửa `/etc/crucible/mirror.env` qua tài khoản `ops`. `runtime-api` không có
  quyền này (tài khoản `crucible` chỉ được `docker system dial-stdio`).

### 5.5. Bộ nhớ

| Dịch vụ | Giới hạn (`mem_limit`) | Ghi chú |
|---|---|---|
| `postgres` | 1 GiB | `shared_buffers` 256 MB |
| `keycloak` | 1 GiB | `-Xmx512m` như dev |
| `rabbitmq`, `seaweedfs` | 512 MiB mỗi dịch vụ | |
| `content-service`, `learning-service` | 768 MiB mỗi dịch vụ | `MaxRAMPercentage=75` đã có trong Dockerfile |
| `runtime-api`, `web`, `caddy` | 256 MiB mỗi dịch vụ | |

Tổng giới hạn 5,25 GiB trong 10 GiB. Số đo thật ghi vào `docs/spikes/S5.md`, chỉnh giới hạn nếu cần.

## 6. Dữ liệu

Không có migration. Volume: `postgres-data`, `rabbitmq-data`, `seaweedfs-data`, `caddy-data` (CA nội bộ và chứng chỉ).

## 7. Ảnh hưởng tới module khác

| Module | Ảnh hưởng | Cách xử lý |
|---|---|---|
| M2, M3 | Chạy sau proxy, lấy token và khóa từ địa chỉ nội bộ | Chỉ biến môi trường; báo chủ module nếu cần sửa mã |
| M2 | Tên image bài lab trong ví dụ đặc tả bài lab | Pull request riêng cho `contracts/` |
| M1 (PR #64 đang mở) | `e2e_test.go`, `docker_test.go` cùng đổi tên image | PR merge sau giải quyết xung đột |

## 8. Kiểm chứng

| Tiêu chí | Cách làm |
|---|---|
| CI | `docker compose -f deploy/compose.yaml config` với `.env.example`; `shellcheck` cho script; workflow `images.yml` đẩy được image ở lần merge đầu |
| SC-001–SC-006 | Chạy thật trên máy vật lý, ghi lệnh và kết quả vào `docs/spikes/S5.md` mục 4 và nhật ký |
| SC-007 | `grep -rn crucible-project` |
