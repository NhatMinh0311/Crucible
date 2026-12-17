#!/usr/bin/env bash
# Triển khai một phiên bản lên cr-server (CR-DOC-04 mục 5.1; spec 008 FR-010).
#   /opt/crucible/deploy.sh <tag>        tag: main-<sha 7 ký tự> hoặc phiên bản phát hành
# Chạy bằng tài khoản quản trị ops trong /opt/crucible (nơi infra/push-deploy.sh đặt thư mục deploy/ và .env).
# Quay lui: chạy lại với tag thành công trước đó trong deploy.log.
# CRUCIBLE_NO_PULL=1 bỏ qua kéo image của ứng dụng (đã nạp bằng docker load).
set -euo pipefail

cd "$(dirname "$(readlink -f "$0")")"
TAG="${1:?Cách dùng: deploy.sh <tag>}"
LOG=deploy.log
APP_UID=10001        # người dùng của image runtime-api
KEYCLOAK_UID=1000    # người dùng của image Keycloak
SEAWEEDFS_UID=1000   # người dùng seaweed mà entrypoint của image SeaweedFS hạ quyền xuống

log() { printf '==> %s\n' "$*"; }
die() { printf 'Lỗi: %s\n' "$*" >&2; exit 1; }
finish() {
  local result=$1
  printf '%s %s %s\n' "$(date -Is)" "$TAG" "$result" >> "$LOG"
  if [ "$result" != ok ]; then
    local prev
    prev="$(awk '$3 == "ok" { t = $2 } END { print t }' "$LOG")"
    [ -n "$prev" ] && printf 'Quay lui: %s %s\n' "$0" "$prev" >&2
    exit 1
  fi
}

# 1. Cấu hình và bí mật
[ -f .env ] || die "thiếu /opt/crucible/.env (mẫu: .env.example)"
[ "$(stat -c %a .env)" = 600 ] || die ".env phải có quyền 600"
required=(CRUCIBLE_DOMAIN POSTGRES_PASSWORD RUNTIME_DB_PASSWORD CONTENT_DB_PASSWORD LEARNING_DB_PASSWORD
  KEYCLOAK_DB_PASSWORD RABBITMQ_USER RABBITMQ_PASSWORD KEYCLOAK_ADMIN_PASSWORD CONTENT_CLIENT_SECRET
  LEARNING_CLIENT_SECRET RUNTIME_CLIENT_SECRET DEMO_USERS_PASSWORD S3_ACCESS_KEY S3_SECRET_KEY RECORDING_URL_KEY
  GRAFANA_ADMIN_PASSWORD DOZZLE_PASSWORD)
set -a
# shellcheck disable=SC1091 # .env chỉ có trên cr-server
. ./.env
set +a
for v in "${required[@]}"; do
  [ -n "${!v:-}" ] || die "biến $v trong .env đang rỗng"
  # Giá trị được thay vào JSON và URL: chỉ nhận ký tự an toàn (ví dụ openssl rand -base64 24 | tr -d '/+=').
  [[ "${!v}" =~ ^[A-Za-z0-9._-]+$ ]] || die "biến $v chỉ được chứa chữ, số và . _ -"
done
# Khóa ký đường dẫn tải bản ghi phiên: ít nhất 32 byte (spec 009 FR-011; ví dụ openssl rand -hex 32).
[ "${#RECORDING_URL_KEY}" -ge 32 ] || die "RECORDING_URL_KEY cần ít nhất 32 ký tự (openssl rand -hex 32)"

log "Chuẩn bị bí mật trong secrets/"
sudo install -d -m 755 -o "$(id -u)" -g "$(id -g)" secrets
# Chỉ thay các biến liệt kê: realm có chuỗi ${...} của Keycloak cần giữ nguyên.
# shellcheck disable=SC2016 # danh sách biến cho envsubst, không mở rộng ở đây
subst='${CRUCIBLE_DOMAIN} ${CONTENT_CLIENT_SECRET} ${LEARNING_CLIENT_SECRET} ${RUNTIME_CLIENT_SECRET} ${DEMO_USERS_PASSWORD} ${S3_ACCESS_KEY} ${S3_SECRET_KEY}'
render() { # $1=mẫu $2=đích $3=chủ sở hữu
  local tmp
  tmp="$(mktemp)"
  envsubst "$subst" < "$1" > "$tmp"
  jq empty "$tmp" || die "$1 sau khi thay biến không phải JSON hợp lệ"
  sudo install -m 600 -o "$3" -g "$3" "$tmp" "$2"
  rm -f "$tmp"
}
render keycloak/realm-crucible.json secrets/realm-crucible.json "$KEYCLOAK_UID"
# Chủ sở hữu root với quyền 600 làm cổng S3 không đọc được cấu hình, SeaweedFS khởi động lại liên tục.
render seaweedfs/s3.json secrets/s3.json "$SEAWEEDFS_UID"

# Tài khoản Dozzle (mật khẩu băm bcrypt) và thư mục chỉ số sao lưu (người dùng postgres, uid 70, của image backup ghi;
# node-exporter đọc).
DOZZLE_IMAGE=amir20/dozzle:v11.6.3
users="$(mktemp)"
docker run --rm "$DOZZLE_IMAGE" generate admin --password "$DOZZLE_PASSWORD" --name Admin > "$users" ||
  die "không tạo được tài khoản Dozzle"
sudo install -d -m 700 secrets/dozzle
sudo install -m 600 "$users" secrets/dozzle/users.yml
rm -f "$users"
sudo install -d -m 755 -o 70 -g 70 backup-metrics

# Khóa SSH của runtime-api (cloud-init đặt tại ssh/runtime-api) và khóa máy của cr-lab (create-vms.sh ghi vào
# known_hosts của ops) được chép cho người dùng của container.
[ -f ssh/runtime-api ] || die "thiếu khóa ssh/runtime-api (infra/cloud-init/cr-server.yaml)"
grep '^cr-lab ' ~/.ssh/known_hosts > /dev/null 2>&1 || die "known_hosts của ops chưa có khóa máy cr-lab (infra/create-vms.sh bước 8)"
sudo install -d -m 700 -o "$APP_UID" -g "$APP_UID" secrets/ssh
sudo install -m 600 -o "$APP_UID" -g "$APP_UID" ssh/runtime-api secrets/ssh/runtime-api
sudo install -m 600 -o "$APP_UID" -g "$APP_UID" ssh/config secrets/ssh/config
grep '^cr-lab ' ~/.ssh/known_hosts | sudo install -m 600 -o "$APP_UID" -g "$APP_UID" /dev/stdin secrets/ssh/known_hosts

# 2. Image: kéo trước, lỗi thì dừng khi chưa đổi gì (Compose ưu tiên biến của shell hơn .env)
log "Kéo image $TAG"
export IMAGE_TAG="$TAG"
# CRUCIBLE_NO_PULL=1: dùng image đã nạp sẵn trên máy (thử trước khi image được đẩy lên GHCR).
if [ "${CRUCIBLE_NO_PULL:-}" = 1 ]; then
  docker compose pull --quiet caddy postgres rabbitmq seaweedfs keycloak prometheus node-exporter grafana dozzle backup ||
    finish pull-failed
else
  docker compose pull --quiet || finish pull-failed
fi

# 3. Ghi tag vào .env để lệnh docker compose về sau dùng đúng phiên bản; khởi động, Compose chỉ tạo lại dịch vụ có
#    image hoặc cấu hình thay đổi
if grep -q '^IMAGE_TAG=' .env; then
  sed -i "s/^IMAGE_TAG=.*/IMAGE_TAG=$TAG/" .env
else
  printf 'IMAGE_TAG=%s\n' "$TAG" >> .env
fi
log "Khởi động dịch vụ"
docker compose up -d --wait --wait-timeout 600 --remove-orphans || finish up-failed
docker compose exec -T caddy caddy reload --config /etc/caddy/Caddyfile > /dev/null || finish caddy-failed
docker compose cp caddy:/data/caddy/pki/authorities/local/root.crt caddy-root.crt > /dev/null

# 4. Kiểm tra sau triển khai
log "Kiểm tra sau triển khai"
./smoke.sh || finish smoke-failed
finish ok
log "Xong: $TAG"
