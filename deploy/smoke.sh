#!/usr/bin/env bash
# Kiểm tra sau triển khai (CR-DOC-04 mục 5.1; spec 008 FR-011): healthz của từng dịch vụ qua Caddy, rồi một phiên thật
# trên cr-lab: tạo phiên bằng token của content-service, chờ READY, chạy lệnh kiểm tra, kết thúc phiên.
# Chạy trong /opt/crucible trên cr-server; deploy.sh gọi sau khi khởi động.
set -euo pipefail

cd "$(dirname "$(readlink -f "$0")")"
set -a
# shellcheck disable=SC1091 # .env chỉ có trên cr-server
. ./.env
set +a
BASE="https://$CRUCIBLE_DOMAIN"
LAB_IMAGE="${SMOKE_LAB_IMAGE:-ghcr.io/nhatminh0311/crucible-labs/ubuntu-nginx:1.1.0}"
http() { curl -fsS --max-time 30 --cacert caddy-root.crt --resolve "$CRUCIBLE_DOMAIN:443:127.0.0.1" "$@"; }
step() { printf -- '--- %s\n' "$*"; }
fail() { printf 'THẤT BẠI: %s\n' "$*" >&2; exit 1; }

# Thử lại trong 60 giây: ngay sau khi Caddy nạp lại cấu hình hoặc dịch vụ vừa khởi động có thể trả 503 thoáng qua.
retry() { local _; for _ in $(seq 30); do "$@" > /dev/null 2>&1 && return 0; sleep 2; done; "$@" > /dev/null; }
up() { http "$1" | jq -e '.status == "UP"'; }

step "healthz"
retry http "$BASE/" || fail "web"
retry http "$BASE/api/runtime/healthz" || fail "runtime-api"
retry up "$BASE/api/content/actuator/health" || fail "content-service"
retry up "$BASE/api/learning/actuator/health" || fail "learning-service"
issuer="$(http "$BASE/auth/realms/crucible/.well-known/openid-configuration" | jq -r .issuer)"
[ "$issuer" = "$BASE/auth/realms/crucible" ] || fail "issuer của Keycloak là $issuer"

step "token của content-service"
token="$(http "$BASE/auth/realms/crucible/protocol/openid-connect/token" -d grant_type=client_credentials \
  -d client_id=content-service --data-urlencode "client_secret=$CONTENT_CLIENT_SECRET" | jq -r .access_token)"
if [ -z "$token" ] || [ "$token" = null ]; then fail "không lấy được token"; fi
api() { http -H "Authorization: Bearer $token" -H 'Content-Type: application/json' "$@"; }

step "tạo phiên trên cr-lab"
body="$(jq -n --arg image "$LAB_IMAGE" '{ownerUserId: "00000000-0000-4000-8000-00000000c0de", priority: "PRACTICE",
  quotaAccountRef: "system:smoke", labels: {purpose: "smoke"},
  environment: {image: $image, profile: "small", ttlMinutes: 10, idleMinutes: 10, maxExtensionMinutes: 0, network: "none"}}')"
sid="$(api -X POST "$BASE/api/runtime/v1/sessions" -H "Idempotency-Key: $(cat /proc/sys/kernel/random/uuid)" -d "$body" | jq -r .id)"
if [ -z "$sid" ] || [ "$sid" = null ]; then fail "không tạo được phiên"; fi
cleanup() { api -X POST "$BASE/api/runtime/v1/sessions/$sid/terminate" -d '{"reason":"CANCELLED"}' > /dev/null 2>&1 || true; }
trap cleanup EXIT

phase=""
for _ in $(seq 90); do
  phase="$(api "$BASE/api/runtime/v1/sessions/$sid" | jq -r .phase)"
  case "$phase" in READY) break ;; FAILED | TERMINATED | LOST) fail "phiên $sid ở pha $phase" ;; esac
  sleep 2
done
[ "$phase" = READY ] || fail "phiên $sid chưa READY sau 180 giây (pha $phase)"

step "chạy lệnh kiểm tra"
out="$(api -X POST "$BASE/api/runtime/v1/sessions/$sid/exec" \
  -d '{"purpose":"CHECK","script":"echo crucible-smoke","timeoutSeconds":10}')"
echo "$out" | jq -e '.exitCode == 0 and (.stdout | contains("crucible-smoke"))' > /dev/null || fail "exec: $out"

step "kết thúc phiên"
api -X POST "$BASE/api/runtime/v1/sessions/$sid/terminate" -d '{"reason":"COMPLETED"}' | jq -e '.phase == "TERMINATED"' > /dev/null \
  || fail "không kết thúc được phiên $sid"
trap - EXIT
echo "Kiểm tra sau triển khai đạt (phiên $sid)"
