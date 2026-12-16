# Danh sách việc: Triển khai lên môi trường chuẩn

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/008-trien-khai/spec.md` |
| Kế hoạch | `specs/008-trien-khai/plan.md` |

## Giai đoạn 1: Tên image

- [x] T001 Pull request riêng: đổi tên image trong `contracts/lab-spec/examples/` — Kiểm chứng: job `contracts` đạt
- [x] T002 Đổi `ghcr.io/crucible-project/` thành `ghcr.io/nhatminh0311/` trong mã M1, kiểm thử, CI, `images/`, tài liệu (FR-001) — Kiểm chứng: `grep -rn crucible-project` chỉ còn nhật ký; `go test ./internal/config/...` đạt

## Giai đoạn 2: Image và CI

- [x] T003 [P] `services/runtime/Dockerfile` nền alpine có `openssh-client`, người dùng 10001; `dev/compose.yaml` chạy bằng root — Kiểm chứng: `docker compose -f dev/compose.yaml --profile runtime up -d --wait` healthy; `docker run --entrypoint ssh <image> -V`
- [x] T004 [P] `web/src/shell/auth/oidc.ts` mặc định `<origin>/auth/realms/crucible`; `web/.env.development` giữ địa chỉ dev (FR-003) — Kiểm chứng: `npm run typecheck`, `npm test`
- [x] T005 [P] `web/Dockerfile`: build Vite, phục vụ bằng Caddy, trả `index.html` cho đường dẫn của ứng dụng — Kiểm chứng: `docker build`, `curl` `/` và `/classes/x` trả 200
- [x] T006 `.github/workflows/images.yml`: build, quét Trivy, đẩy image khi merge vào `main` (FR-002); job kiểm tra `deploy/` trong `ci.yml` — Kiểm chứng: chạy workflow trên nhánh bằng `workflow_dispatch` ở chế độ không đẩy

## Giai đoạn 3: deploy/

- [x] T007 `deploy/compose.yaml`, `.env.example`, `postgres/`, `seaweedfs/s3.json` (FR-004, FR-009, FR-013) — Kiểm chứng: `docker compose config` không lỗi
- [x] T008 `deploy/caddy/Caddyfile` (FR-005) — Kiểm chứng: `caddy validate` trong container
- [x] T009 `deploy/keycloak/realm-crucible.json` từ realm dev: địa chỉ `https://crucible.local`, secret và mật khẩu tài khoản mẫu dạng `${BIẾN}` (FR-006) — Kiểm chứng: `envsubst` ra JSON hợp lệ (`jq`)
- [x] T010 `deploy/deploy.sh`, `deploy/smoke.sh`, `deploy/ssh/config` (FR-008, FR-010, FR-011) — Kiểm chứng: `shellcheck`
- [x] T011 `infra/push-deploy.sh` (FR-012) — Kiểm chứng: `shellcheck`

## Giai đoạn 4: infra/

- [x] T012 [P] cloud-init `cr-server`: Tailscale tùy chọn, `jq`, `gettext-base`; `create-vms.sh` truyền `TAILSCALE_AUTHKEY`, mặc định bộ nhớ (FR-015, FR-016) — Kiểm chứng: `cloud-init schema` trên tệp đã thay biến
- [x] T013 [P] cloud-init `cr-lab`: `crucible-gvisor-cleanup.service`, `crucible-mirror.service` (FR-014) — Kiểm chứng: `cloud-init schema`; `systemd-analyze verify` trên `cr-lab`
- [x] T014 Áp dụng T012, T013 cho hai máy ảo đang có (không dựng lại): đổi `cr-server` lên 10 GiB bằng `virsh`, cài hai dịch vụ systemd lên `cr-lab` — Kiểm chứng: `virsh dominfo`; khởi động lại `cr-lab`, `crucible-mirror` chạy lại (SC-004)

## Giai đoạn 5: Chạy thật

- [ ] T015 Lần merge đầu: đặt các package GHCR công khai (trưởng nhóm làm trên GitHub) — Kiểm chứng: `docker pull` không cần đăng nhập
- [x] T016 Triển khai lên `cr-server` bằng `push-deploy.sh`; sửa lỗi phát sinh — Kiểm chứng: SC-001, SC-003
- [x] T017 Đăng nhập `sv1` qua `https://crucible.local`, terminal gõ được lệnh — Kiểm chứng: SC-002
- [x] T018 Triển khai lại cùng tag, quay lui về tag trước — Kiểm chứng: SC-005
- [x] T019 Đo bộ nhớ `cr-server` dưới tải; viết `docs/spikes/S5.md` (phần `cr-lab` đã đo ngày 16/12 và phần `cr-server`); `SANDBOX_OVERHEAD_MEMORY` 80 MiB trong CR-MOD-M1 mục 12, CR-DOC-04 mục 10 — Kiểm chứng: SC-006

## Giai đoạn 6: Tài liệu

- [x] T020 CR-DOC-04 mục 3.4, 5 (`push-deploy.sh`, định tuyến, bộ nhớ dịch vụ), CONTRIBUTING (triển khai), CR-DOC-08 — Kiểm chứng: đọc soát, đường dẫn tồn tại

## Kết quả

Kiểm chứng ngày 16/12/2026 trên hai máy ảo của máy vật lý (`cr-server` 10 GiB, `cr-lab` 6 GiB), image build trên máy và
nạp bằng `docker load` (`CRUCIBLE_NO_PULL=1`) vì image chỉ được đẩy lên GHCR sau khi merge:

| Tiêu chí | Kết quả |
|---|---|
| SC-001 | `push-deploy.sh main-715027f`: chín dịch vụ healthy ở lần đầu; kiểm tra sau triển khai đạt sau khi thêm thử lại cho lỗi 503 thoáng qua lúc Caddy nạp lại cấu hình. Chưa dựng lại hai máy ảo từ đầu bằng `create-vms.sh` (cloud-init mới được áp dụng tay lên máy đang có, T014) |
| SC-002 | Chrome không giao diện, ánh xạ `crucible.local` tới `cr-server`: `sv1` đăng nhập qua `/auth`, terminal `wss://crucible.local/api/runtime/v1/terminal` chạy `echo` trả đúng kết quả; `gv1` mở trang Lớp học, `GET /api/learning/v1/classes` trả 200 |
| SC-003 | Container phiên chạy trên `cr-lab`, runtime `runsc`, giới hạn 336 MiB; `cr-server` không có container phiên |
| SC-004 | Khởi động lại và tắt đột ngột (`virsh reset`) `cr-lab`: `crucible-mirror` chạy lại trong khoảng 1 phút |
| SC-005 | Triển khai lại cùng tag: không dịch vụ nào khởi động lại. Tag khác rồi quay lui: chỉ bốn dịch vụ ứng dụng được tạo lại, dữ liệu giữ nguyên. Kéo image lỗi: dừng trước khi đổi gì, `.env` giữ tag cũ, in lệnh quay lui |
| SC-006 | Khoảng 1,3 GiB cho chín dịch vụ, tổng giới hạn 5,25 GiB (`docs/spikes/S5.md` mục 3.3) |
| SC-007 | Không còn `crucible-project` ngoài `contracts/` (pull request #65) và đặc tả này |

Sai khác so với kế hoạch:

- Không dùng `deploy/rabbitmq/definitions.json`: các dịch vụ tự khai báo exchange `crucible.events` khi khởi động.
- Kiểm chứng đã làm khác với ghi trong việc: T003 kiểm tra image (`ssh -V`, `id`) và `docker compose config` của
  `dev/compose.yaml`, chưa khởi động lại `runtime-api` của môi trường phát triển; T006 không chạy được `workflow_dispatch`
  trên nhánh (workflow chỉ chạy tay được khi đã có trên `main`), thay bằng sự kiện `pull_request` chỉ build và quét;
  T012, T013 kiểm tra `cloud-init schema` trên `cr-server` (cả hai tệp hợp lệ) và `systemd-analyze verify` trên `cr-lab`.
- Realm giữ các tài khoản mẫu (`admin`, `gv1`, `gv2`, `tg1`, `sv1`–`sv5`) với mật khẩu `DEMO_USERS_PASSWORD` để demo.
- `deploy.sh` thêm `CRUCIBLE_NO_PULL`, kiểm tra ký tự của secret và JSON sau khi thay biến.
- T015 (đặt package GHCR công khai) làm sau khi merge.
