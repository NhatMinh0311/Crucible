# Danh sách việc: Triển khai lên môi trường chuẩn

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/008-trien-khai/spec.md` |
| Kế hoạch | `specs/008-trien-khai/plan.md` |

## Giai đoạn 1: Tên image

- [ ] T001 Pull request riêng: đổi tên image trong `contracts/lab-spec/examples/` — Kiểm chứng: job `contracts` đạt
- [ ] T002 Đổi `ghcr.io/crucible-project/` thành `ghcr.io/nhatminh0311/` trong mã M1, kiểm thử, CI, `images/`, tài liệu (FR-001) — Kiểm chứng: `grep -rn crucible-project` chỉ còn nhật ký; `go test ./internal/config/...` đạt

## Giai đoạn 2: Image và CI

- [ ] T003 [P] `services/runtime/Dockerfile` nền alpine có `openssh-client`, người dùng 10001; `dev/compose.yaml` chạy bằng root — Kiểm chứng: `docker compose -f dev/compose.yaml --profile runtime up -d --wait` healthy; `docker run --entrypoint ssh <image> -V`
- [ ] T004 [P] `web/src/shell/auth/oidc.ts` mặc định `<origin>/auth/realms/crucible`; `web/.env.development` giữ địa chỉ dev (FR-003) — Kiểm chứng: `npm run typecheck`, `npm test`
- [ ] T005 [P] `web/Dockerfile`: build Vite, phục vụ bằng Caddy, trả `index.html` cho đường dẫn của ứng dụng — Kiểm chứng: `docker build`, `curl` `/` và `/classes/x` trả 200
- [ ] T006 `.github/workflows/images.yml`: build, quét Trivy, đẩy image khi merge vào `main` (FR-002); job kiểm tra `deploy/` trong `ci.yml` — Kiểm chứng: chạy workflow trên nhánh bằng `workflow_dispatch` ở chế độ không đẩy

## Giai đoạn 3: deploy/

- [ ] T007 `deploy/compose.yaml`, `.env.example`, `postgres/`, `rabbitmq/definitions.json` (FR-004, FR-009, FR-013) — Kiểm chứng: `docker compose config` không lỗi
- [ ] T008 `deploy/caddy/Caddyfile` (FR-005) — Kiểm chứng: `caddy validate` trong container
- [ ] T009 `deploy/keycloak/realm-crucible.json` từ realm dev: địa chỉ `https://crucible.local`, secret dạng `${BIẾN}`, bỏ người dùng mẫu trừ `admin` (FR-006) — Kiểm chứng: `envsubst` ra JSON hợp lệ (`jq`)
- [ ] T010 `deploy/deploy.sh`, `deploy/smoke.sh`, `deploy/ssh/config` (FR-008, FR-010, FR-011) — Kiểm chứng: `shellcheck`
- [ ] T011 `infra/push-deploy.sh` (FR-012) — Kiểm chứng: `shellcheck`

## Giai đoạn 4: infra/

- [ ] T012 [P] cloud-init `cr-server`: Tailscale tùy chọn, `jq`, `gettext-base`; `create-vms.sh` truyền `TAILSCALE_AUTHKEY`, mặc định bộ nhớ (FR-015, FR-016) — Kiểm chứng: `cloud-init schema` trên tệp đã thay biến
- [ ] T013 [P] cloud-init `cr-lab`: `crucible-gvisor-cleanup.service`, `crucible-mirror.service` (FR-014) — Kiểm chứng: `cloud-init schema`; `systemd-analyze verify` trên `cr-lab`
- [ ] T014 Áp dụng T012, T013 cho hai máy ảo đang có (không dựng lại): đổi `cr-server` lên 10 GiB bằng `virsh`, cài hai dịch vụ systemd lên `cr-lab` — Kiểm chứng: `virsh dominfo`; khởi động lại `cr-lab`, `crucible-mirror` chạy lại (SC-004)

## Giai đoạn 5: Chạy thật

- [ ] T015 Lần merge đầu: đặt các package GHCR công khai (trưởng nhóm làm trên GitHub) — Kiểm chứng: `docker pull` không cần đăng nhập
- [ ] T016 Triển khai lên `cr-server` bằng `push-deploy.sh`; sửa lỗi phát sinh — Kiểm chứng: SC-001, SC-003
- [ ] T017 Đăng nhập `sv1` qua `https://crucible.local`, terminal gõ được lệnh — Kiểm chứng: SC-002
- [ ] T018 Triển khai lại cùng tag, quay lui về tag trước — Kiểm chứng: SC-005
- [ ] T019 Đo bộ nhớ `cr-server` dưới tải; viết `docs/spikes/S5.md` (phần `cr-lab` đã đo ngày 16/12 và phần `cr-server`); `SANDBOX_OVERHEAD_MEMORY` 80 MiB trong CR-MOD-M1 mục 12, CR-DOC-04 mục 10 — Kiểm chứng: SC-006

## Giai đoạn 6: Tài liệu

- [ ] T020 CR-DOC-04 mục 3.4, 5 (`push-deploy.sh`, định tuyến, bộ nhớ dịch vụ), CONTRIBUTING (triển khai), CR-DOC-08 — Kiểm chứng: đọc soát, đường dẫn tồn tại
