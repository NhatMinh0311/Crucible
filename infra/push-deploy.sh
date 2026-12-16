#!/usr/bin/env bash
# Đưa cấu hình triển khai của đúng commit lên cr-server rồi triển khai (CR-DOC-04 mục 3.4, 5.1; spec 008 FR-012).
#   infra/push-deploy.sh main-<sha 7 ký tự>
# Chạy trên máy quản trị trong kho mã. Thư mục deploy/ của commit trong tag được giải nén vào /opt/crucible; .env và
# secrets/ trên cr-server không bị ghi đè. Lần đầu: scp .env ops@10.77.0.10:/opt/crucible/.env (quyền 600).
#
# Biến môi trường: CR_SERVER (mặc định ops@10.77.0.10); CRUCIBLE_NO_PULL=1 chuyển cho deploy.sh.
set -euo pipefail

TAG="${1:?Cách dùng: push-deploy.sh main-<sha>}"
HOST="${CR_SERVER:-ops@10.77.0.10}"
cd "$(dirname "$0")/.."

case "$TAG" in
  main-*) REV="${TAG#main-}" ;;
  *) echo "Tag phải có dạng main-<sha>" >&2; exit 1 ;;
esac
git fetch --quiet origin main
git rev-parse --verify --quiet "$REV^{commit}" > /dev/null || { echo "Không tìm thấy commit $REV" >&2; exit 1; }

echo "==> Đưa deploy/ của $REV lên $HOST:/opt/crucible"
# shellcheck disable=SC2029 # biến được mở rộng ở máy quản trị là có chủ ý
ssh "$HOST" "sudo install -d -m 755 -o \$(id -u) -g \$(id -g) /opt/crucible"
git archive "$REV" deploy | ssh "$HOST" "tar -x -C /opt/crucible --strip-components=1"

echo "==> Triển khai $TAG"
# shellcheck disable=SC2029
ssh "$HOST" "CRUCIBLE_NO_PULL=${CRUCIBLE_NO_PULL:-} /opt/crucible/deploy.sh $TAG"
