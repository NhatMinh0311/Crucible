# Đặc tả: Triển khai lên môi trường chuẩn

| Thuộc tính | Giá trị |
|---|---|
| Mã | 008-trien-khai |
| Module | Hạ tầng, nền tảng (trưởng nhóm) |
| Mốc | MB (#15, #16) |
| Trạng thái | Đã duyệt (16/12/2026) |
| Ngày lập | 16/12/2026 |
| Issue | #15, #16; kết quả phần `cr-server` của #10 (S5) |
| Tài liệu liên quan | CR-DOC-04 mục 3, 5; CR-DOC-05 T2, T3; CR-DOC-06 mục 3 (S5), mục 6; ADR-0003, ADR-0004, ADR-0008, ADR-0009; CR-MOD-M1 mục 3.1, 12; CR-DOC-03 mục 6 |
| Yêu cầu ban đầu | #15 "Hạ tầng môi trường chuẩn: script và cloud-init cho cr-server, cr-lab; Docker, gVisor, ufw"; #16 "Triển khai: deploy/compose.yaml, Caddy, deploy.sh, build image lên GHCR trong CI" |

## 1. Mục tiêu

Đưa toàn bộ hệ thống lên môi trường chuẩn hai máy ảo bằng script, để mọi chức năng đáp ứng tiêu chí "chạy trên môi
trường chuẩn qua script triển khai" (CR-DOC-06 mục 6, tiêu chí 3). Hiện kho mã chưa có `deploy/`, CI chưa đẩy image,
và giao diện chưa có image, nên chưa chức năng nào của ba module đạt tiêu chí này.

Phần lớn #15 đã có từ thử nghiệm S1 (PR #51): `infra/create-vms.sh`, cloud-init của hai máy, gVisor, `ufw`, khóa SSH của
`runtime-api`. Đặc tả này bổ sung phần còn thiếu của #15 và hiện thực toàn bộ #16.

## 2. Phạm vi

| Thuộc phạm vi | Ngoài phạm vi |
|---|---|
| Đổi tên image từ `ghcr.io/crucible-project/` sang `ghcr.io/nhatminh0311/` trong mã, kiểm thử, tài liệu (mục 8) | Giám sát, sao lưu: Prometheus, Grafana, Dozzle, `node-exporter`, tác vụ `backup` (#17) |
| CI build và đẩy image của `runtime-api`, `content-service`, `learning-service`, `web` với tag `main-<sha7>` khi merge vào `main`; image bộ công cụ, máy chủ gói, image nền bài lab theo phiên bản; quét Trivy | Phát hành theo tag `vX.Y.Z`, kiểm thử nâng cấp (CR-DOC-04 mục 6) |
| Image `web`; giao diện lấy địa chỉ Keycloak theo tên miền đang mở, không đóng cứng lúc build | Hướng dẫn cài đặt `docs/install/` cho đơn vị khác (CR-DOC-04 mục 6) |
| `deploy/compose.yaml` với `caddy`, `postgres`, `rabbitmq`, `seaweedfs`, `keycloak`, `runtime-api`, `content-service`, `learning-service`, `web` | Áp dụng thay đổi realm về sau bằng keycloak-config-cli (CR-DOC-04 mục 5.2); lần này realm chỉ được nạp khi khởi tạo |
| Caddy: `https://crucible.local`, `tls internal`, định tuyến `/api/<module>`, `/auth`, terminal WebSocket, giao diện | Nhiều máy phiên |
| `deploy.sh <tag>`, kiểm tra sau triển khai, quay lui bằng tag trước | |
| `runtime-api` điều khiển Docker Engine của `cr-lab` qua `DOCKER_HOST=ssh://` | |
| Máy chủ gói `crucible-mirror` trên `cr-lab`, tự chạy lại sau khi `cr-lab` khởi động lại | |
| Tailscale trên `cr-server`, tùy chọn qua `TAILSCALE_AUTHKEY` | |
| Kích thước máy ảo: `cr-server` 10 GiB, `cr-lab` mặc định 16 GB qua `LAB_MEMORY_MIB` | |
| Đo phần `cr-server` của S5 sau khi triển khai; ghi `docs/spikes/S5.md`; `SANDBOX_OVERHEAD_MEMORY` 80 MiB | |

## 3. Câu chuyện người dùng

### US1 — Dựng lại môi trường chuẩn từ đầu bằng script (ưu tiên P1)

Là trưởng nhóm, tôi muốn dựng lại hai máy ảo và toàn bộ dịch vụ bằng vài lệnh, để môi trường chuẩn tái lập được khi
hỏng (Q12).

**Kịch bản chấp nhận**:
1. **Cho** máy vật lý có libvirt, **khi** chạy `infra/create-vms.sh`, **thì** có `cr-server` 10 GiB và `cr-lab` theo
   `LAB_MEMORY_MIB` (mặc định 16 GB), cloud-init cài xong Docker Engine trên cả hai máy, gVisor và `ufw` trên `cr-lab`.
2. **Cho** hai máy đã dựng và `.env` đã chép lên `cr-server`, **khi** chạy script triển khai với một tag, **thì** mọi
   dịch vụ ở trạng thái healthy và kiểm tra sau triển khai đạt.
3. **Cho** `TAILSCALE_AUTHKEY` được đặt khi dựng, **thì** `cr-server` tham gia tailnet; không đặt thì bỏ qua và vẫn dựng
   thành công.

### US2 — Triển khai một phiên bản mới, quay lui khi lỗi (ưu tiên P1)

Là trưởng nhóm, sau khi merge vào `main`, tôi muốn đưa phiên bản mới lên môi trường chuẩn bằng một lệnh, và quay về
phiên bản trước nếu kiểm tra sau triển khai thất bại.

**Kịch bản chấp nhận**:
1. **Cho** CI đã đẩy image tag `main-<sha7>`, **khi** chạy `deploy.sh main-<sha7>`, **thì** chỉ dịch vụ có image hoặc
   cấu hình thay đổi bị khởi động lại, và `deploy.log` ghi tag cùng thời điểm.
2. **Cho** kiểm tra sau triển khai thất bại, **khi** chạy `deploy.sh` với tag trước đó trong `deploy.log`, **thì** hệ
   thống chạy lại phiên bản cũ; dữ liệu không mất.

### US3 — Người dùng dùng hệ thống qua một địa chỉ (ưu tiên P1)

Là sinh viên hoặc giảng viên, tôi mở `https://crucible.local`, đăng nhập và làm bài trên terminal.

**Kịch bản chấp nhận**:
1. **Cho** máy vật lý có dòng `crucible.local` trong `/etc/hosts` và đã nhập chứng chỉ CA của Caddy, **khi** mở
   `https://crucible.local`, **thì** giao diện tải được và nút đăng nhập chuyển tới Keycloak tại `/auth`.
2. **Cho** người dùng đã đăng nhập, **khi** giao diện gọi `/api/runtime`, `/api/content`, `/api/learning`, **thì** yêu
   cầu tới đúng dịch vụ, token được chấp nhận (`iss` là `https://crucible.local/auth/realms/crucible`).
3. **Cho** một phiên `READY`, **khi** mở terminal, **thì** kết nối `wss://crucible.local/api/runtime/v1/terminal` gõ lệnh
   được (CR-DOC-03 mục 6).

### US4 — Phiên chạy trên máy phiên riêng (ưu tiên P1)

Là trưởng nhóm, tôi muốn container phiên chỉ chạy trên `cr-lab`, để thoát khỏi sandbox không chạm tới CSDL và Keycloak
(ADR-0009).

**Kịch bản chấp nhận**:
1. **Cho** triển khai xong, **khi** tạo một phiên, **thì** container phiên chạy trên `cr-lab` với runtime `runsc`, không
   chạy trên `cr-server`.
2. **Cho** `cr-lab` khởi động lại, **thì** `crucible-mirror` chạy lại được; phiên `network: mirror` mới cài được gói.

## 4. Yêu cầu chức năng

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| FR-001 | Image dùng tiền tố `ghcr.io/nhatminh0311/crucible/` (dịch vụ, bộ công cụ, máy chủ gói) và `ghcr.io/nhatminh0311/crucible-labs/` (image nền bài lab). Giá trị mặc định của `TOOLS_IMAGE`, `SESSION_IMAGE_PREFIXES`, kiểm thử và tài liệu đổi theo | Điểm đã làm rõ 16/12 |
| FR-002 | Khi merge vào `main`, CI build và đẩy image của bốn dịch vụ với tag `main-<sha7>`; image bộ công cụ, máy chủ gói, image nền bài lab được đẩy với tag phiên bản ghi trong `images/README.md` khi thư mục của chúng thay đổi. Mỗi image được quét Trivy; lỗ hổng mức CRITICAL có bản sửa làm job thất bại | CR-DOC-04 mục 5.1; ADR-0008 |
| FR-003 | Image `web` phục vụ bản build tĩnh của giao diện, trả `index.html` cho đường dẫn không phải tệp tĩnh. Khi không có `VITE_OIDC_AUTHORITY`, giao diện dùng `<origin>/auth/realms/crucible` | CR-DOC-04 mục 3.3 |
| FR-004 | `deploy/compose.yaml` khai báo dự án `crucible` gồm chín dịch vụ ở mục 2; image ứng dụng lấy tag từ `IMAGE_TAG`; mọi dịch vụ có healthcheck và `restart: unless-stopped`; chỉ Caddy mở cổng ra ngoài (80, 443); `stop_grace_period` 25 giây | CR-DOC-04 mục 3.5, 5.1 |
| FR-005 | Caddy phục vụ `crucible.local` bằng `tls internal`: `/auth/*` → Keycloak; `/api/runtime/*`, `/api/content/*`, `/api/learning/*` → dịch vụ tương ứng, bỏ tiền tố; còn lại → `web` | CR-DOC-04 mục 3.3 |
| FR-006 | Keycloak chạy chế độ `start` sau proxy, đường dẫn gốc `/auth`, tên máy `https://crucible.local/auth`; realm nạp từ `deploy/keycloak/realm-crucible.json` khi khởi tạo, với địa chỉ chuyển hướng của `https://crucible.local` và secret của client lấy từ `.env` | ADR-0004; CR-DOC-04 mục 5.2 |
| FR-007 | Dịch vụ lấy khóa công khai và token từ Keycloak qua mạng nội bộ của Compose, nhưng vẫn kiểm tra `iss` là địa chỉ công khai | ADR-0004 |
| FR-008 | `runtime-api` dùng `DOCKER_HOST=ssh://crucible@cr-lab` với khóa trong `/opt/crucible/ssh/` và `known_hosts` cố định; `SANDBOX_OVERHEAD_MEMORY=80MiB`; `MIRROR_CONTAINER=crucible-mirror`; `TERMINAL_PUBLIC_URL`, `TERMINAL_ALLOWED_ORIGINS` theo `https://crucible.local` | CR-DOC-05 T2; CR-MOD-M1 mục 12; S5 |
| FR-009 | PostgreSQL tạo CSDL và tài khoản riêng cho `runtime`, `content`, `learning`, `keycloak` khi khởi tạo volume; mật khẩu từ `.env` | ADR-0001 |
| FR-010 | `deploy.sh <tag>` ghi tag vào `IMAGE_TAG`, `docker compose pull`, `docker compose up -d --wait`, chạy kiểm tra sau triển khai, ghi `<thời điểm> <tag> <kết quả>` vào `/opt/crucible/deploy.log`; thất bại thì in tag trước đó để quay lui | CR-DOC-04 mục 5.1 |
| FR-011 | Kiểm tra sau triển khai: `healthz` của từng dịch vụ qua Caddy; lấy token client credentials của `content-service`; tạo phiên `small` với image nền bài lab; chờ `READY`; chạy lệnh qua `execInSession`; kết thúc phiên | CR-DOC-04 mục 5.1 |
| FR-012 | Script trên máy quản trị đưa thư mục `deploy/` của đúng commit trong tag lên `/opt/crucible` của `cr-server` rồi gọi `deploy.sh`; không cần clone kho mã trên `cr-server` | CR-DOC-04 mục 3.4 |
| FR-013 | Bí mật chỉ nằm trong `/opt/crucible/.env` và `/opt/crucible/secrets/` (quyền 600); kho mã chỉ có `deploy/.env.example` | CR-DOC-04 mục 5.2 |
| FR-014 | `cr-lab` chạy `crucible-mirror` bằng `runsc`; container tự chạy lại sau khi máy khởi động lại, kể cả khi gVisor để lại tệp `.gvisor.filestore.*` từ lần chạy trước | S5; CR-DOC-05 T3 |
| FR-015 | cloud-init của `cr-server` cài Tailscale; tham gia tailnet khi có `TAILSCALE_AUTHKEY`, bỏ qua khi không có | CR-DOC-04 mục 3.3 |
| FR-016 | `create-vms.sh` mặc định `cr-server` 10 GiB, `cr-lab` 16 GB; có hướng dẫn đổi bộ nhớ của máy ảo đã dựng mà không dựng lại | CR-DOC-04 mục 3.2 |

## 5. Tiêu chí thành công

| Mã | Tiêu chí | Cách đo |
|---|---|---|
| SC-001 | Từ hai máy ảo trống, `create-vms.sh` rồi script triển khai đưa toàn bộ dịch vụ lên healthy, kiểm tra sau triển khai đạt | Chạy thật trên máy vật lý, ghi kết quả vào `docs/spikes/S5.md` mục môi trường |
| SC-002 | Đăng nhập bằng `sv1` qua `https://crucible.local`, tạo phiên qua giao diện hoặc kiểm tra sau triển khai, gõ lệnh trên terminal | Thử thủ công, chụp lại kết quả |
| SC-003 | Container phiên chạy trên `cr-lab` với `runsc`; `docker ps` trên `cr-server` không có container phiên | Lệnh kiểm tra trên hai máy |
| SC-004 | Khởi động lại `cr-lab`: `crucible-mirror` chạy lại trong 2 phút | Thử thủ công |
| SC-005 | Triển khai lại cùng tag không khởi động lại dịch vụ nào; quay lui về tag trước giữ nguyên dữ liệu | Thử thủ công |
| SC-006 | Tổng bộ nhớ của các dịch vụ trên `cr-server` khi chạy kiểm tra sau triển khai nằm trong 10 GiB, có số đo từng dịch vụ | `docker stats`, ghi vào `docs/spikes/S5.md` |
| SC-007 | Không còn chuỗi `crucible-project` trong kho mã (trừ nhật ký lịch sử) | `grep -r` |

## 6. Trường hợp biên

| Trường hợp | Xử lý |
|---|---|
| `cr-lab` chưa chạy khi `runtime-api` khởi động | `runtime-api` vẫn lên; sức chứa bằng 0 tới khi đọc được `docker info` (CR-MOD-M1 mục 5.1) |
| Keycloak chưa sẵn sàng khi dịch vụ khởi động | Dịch vụ không gọi discovery lúc khởi động (`auth.go:79`, cấu hình `token-uri` của M2, M3), nên vẫn lên |
| Volume PostgreSQL đã có dữ liệu | Script tạo CSDL không chạy lại; đổi mật khẩu trong `.env` không tự áp dụng (ghi trong hướng dẫn) |
| Image `main-<sha7>` chưa có trên GHCR | `docker compose pull` thất bại; `deploy.sh` dừng trước khi khởi động lại dịch vụ |
| Khóa máy của `cr-lab` đổi do dựng lại | `create-vms.sh` ghi lại `known_hosts` của `cr-server` (đã có từ S1) |
| Package trên GHCR mặc định riêng tư | Đặt công khai một lần cho mỗi package (mục 7); nếu không, `cr-server` cần `docker login` |

## 7. Giả định và phụ thuộc

- Kho mã công khai; package trên GHCR được trưởng nhóm đặt công khai một lần sau lần đẩy đầu tiên (thao tác trên GitHub,
  không làm bằng script).
- `content-service` và `learning-service` đọc cấu hình qua biến môi trường của Spring Boot; đặc tả không sửa mã của M2,
  M3. Nếu cần sửa để chạy sau proxy, việc đó được báo cho chủ module.
- Image bộ công cụ và image nền bài lab hiện chỉ được build tay trên `cr-lab`; sau đặc tả này `cr-lab` kéo từ GHCR.
- Máy vật lý chạy đồng thời `cr-server` 10 GiB và `cr-lab`; khi `cr-lab` 16 GB chạy đầy tải cần đóng bớt ứng dụng trên
  máy vật lý.
- Thay đổi tên image trong `contracts/lab-spec/examples/` đi pull request riêng (AGENTS.md mục 2).

## 8. Điểm đã làm rõ

### Phiên 16/12/2026

- Hỏi: tổ chức `crucible-project` không tồn tại trên GitHub, CI không đẩy được và người khác có thể chiếm tên; xử lý thế
  nào? → Trả lời: đổi sang `ghcr.io/nhatminh0311`.
- Hỏi: bộ nhớ của hai máy ảo? → Trả lời: giữ kiến trúc hai máy; `cr-server` 10 GiB; `cr-lab` mặc định 16 GB qua biến
  `LAB_MEMORY_MIB`, trưởng nhóm tự nâng lên khoảng 20 GB khi demo.
- Hỏi: Tailscale cần auth key của tài khoản bên ngoài? → Trả lời: tùy chọn qua `TAILSCALE_AUTHKEY`.
- Hỏi: giá trị `SANDBOX_OVERHEAD_MEMORY` theo số đo S5 phần `cr-lab`? → Trả lời: 80 MiB, đủ cho phiên `medium` có 60
  tiến trình và dùng gần hết bộ nhớ.
