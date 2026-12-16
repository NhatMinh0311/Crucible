#!/bin/sh
# Sao lưu PostgreSQL lên SeaweedFS (CR-DOC-04 mục 8; spec 011 FR-008).
#   crucible-backup            chạy mãi, mỗi BACKUP_INTERVAL giây một lượt (lượt đầu chạy ngay)
#   crucible-backup once       chạy một lượt rồi thoát (diễn tập, kiểm tra)
# Bản theo giờ: backups/hourly/<csdl>/<UTC yyyymmddThhmmssZ>.dump, giữ KEEP_HOURLY bản mới nhất.
# Bản theo ngày: lượt thành công đầu tiên của mỗi ngày UTC chép thành backups/daily/<csdl>/<yyyymmdd>.dump, giữ KEEP_DAILY.
# Chỉ số crucible_backup_last_success_timestamp{target="<csdl>"} ghi vào METRICS_DIR cho textfile collector của
# node-exporter.
set -eu

: "${PGHOST:=postgres}" "${PGUSER:=postgres}" "${PGPASSWORD:?}"
: "${S3_ENDPOINT:=http://seaweedfs:8333}" "${S3_ACCESS_KEY:?}" "${S3_SECRET_KEY:?}" "${BACKUP_BUCKET:=backups}"
: "${BACKUP_DATABASES:=runtime content learning keycloak}" "${BACKUP_INTERVAL:=3600}"
: "${KEEP_HOURLY:=48}" "${KEEP_DAILY:=14}" "${METRICS_DIR:=/metrics}"
export PGHOST PGUSER PGPASSWORD
export MC_CONFIG_DIR="${TMPDIR:-/tmp}/mcli"

log() { printf '{"time":"%s","level":"%s","msg":"%s"}\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2"; }

metric() { # $1=csdl $2=thời điểm epoch; ghi nguyên tử để node-exporter không đọc tệp dở
  tmp="$METRICS_DIR/.crucible_backup_$1.prom.$$"
  printf '# HELP crucible_backup_last_success_timestamp Lần sao lưu thành công gần nhất (giây UNIX).\n# TYPE crucible_backup_last_success_timestamp gauge\ncrucible_backup_last_success_timestamp{target="%s"} %s\n' "$1" "$2" > "$tmp"
  mv "$tmp" "$METRICS_DIR/crucible_backup_$1.prom"
}

prune() { # $1=tiền tố $2=số bản giữ; tên tệp theo thời gian nên thứ tự chữ là thứ tự thời gian
  mcli ls --json "s3/$BACKUP_BUCKET/$1/" 2>/dev/null | sed -n 's/.*"key":"\([^"]*\)".*/\1/p' | sort -r |
    tail -n "+$(($2 + 1))" | while read -r key; do
      mcli rm --quiet "s3/$BACKUP_BUCKET/$1/$key" >/dev/null && log info "xóa bản cũ $1/$key"
    done
}

once() {
  mcli alias set s3 "$S3_ENDPOINT" "$S3_ACCESS_KEY" "$S3_SECRET_KEY" >/dev/null
  mcli mb --ignore-existing "s3/$BACKUP_BUCKET" >/dev/null
  ts="$(date -u +%Y%m%dT%H%M%SZ)"
  day="${ts%%T*}"
  failed=0
  for db in $BACKUP_DATABASES; do
    file="${TMPDIR:-/tmp}/$db.dump"
    if ! pg_dump -Fc -d "$db" -f "$file"; then
      log error "pg_dump $db thất bại"; failed=1; rm -f "$file"; continue
    fi
    if ! mcli cp --quiet "$file" "s3/$BACKUP_BUCKET/hourly/$db/$ts.dump" >/dev/null; then
      log error "tải bản sao lưu $db thất bại"; failed=1; rm -f "$file"; continue
    fi
    if ! mcli stat "s3/$BACKUP_BUCKET/daily/$db/$day.dump" >/dev/null 2>&1; then
      mcli cp --quiet "s3/$BACKUP_BUCKET/hourly/$db/$ts.dump" "s3/$BACKUP_BUCKET/daily/$db/$day.dump" >/dev/null ||
        { log error "chép bản theo ngày $db thất bại"; failed=1; }
    fi
    log info "sao lưu $db: hourly/$db/$ts.dump, $(stat -c %s "$file") byte"
    rm -f "$file"
    metric "$db" "$(date -u +%s)"
    prune "hourly/$db" "$KEEP_HOURLY"
    prune "daily/$db" "$KEEP_DAILY"
  done
  return "$failed"
}

if [ "${1:-}" = once ]; then
  once
  exit
fi
while true; do
  once || log error "lượt sao lưu có lỗi; thử lại ở lượt sau"
  sleep "$BACKUP_INTERVAL"
done
