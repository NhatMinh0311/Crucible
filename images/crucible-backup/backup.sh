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
: "${KEEP_HOURLY:=48}" "${KEEP_DAILY:=14}" "${METRICS_DIR:=/metrics}" "${BACKUP_RETRY:=300}"
export PGHOST PGUSER PGPASSWORD
export MC_CONFIG_DIR="${TMPDIR:-/tmp}/mcli"
# Đích qua biến MC_HOST_<tên>: không có bí mật trên dòng lệnh, và không dùng alias "s3" vì mcli có sẵn alias đó trỏ tới
# AWS (lượt đầu khi SeaweedFS chưa sẵn sàng từng gửi bản sao lưu sang AWS).
export MC_HOST_crucible="${S3_ENDPOINT%%://*}://$S3_ACCESS_KEY:$S3_SECRET_KEY@${S3_ENDPOINT#*://}"

log() { printf '{"time":"%s","level":"%s","msg":"%s"}\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2"; }

metric() { # $1=csdl $2=thời điểm epoch; ghi nguyên tử để node-exporter không đọc tệp dở
  tmp="$METRICS_DIR/.crucible_backup_$1.prom.$$"
  # Không ghi được chỉ số thì chỉ báo lỗi: bản sao lưu đã nằm trên kho, cảnh báo sao lưu sẽ kêu vì chỉ số cũ.
  if ! { printf '# HELP crucible_backup_last_success_timestamp Lần sao lưu thành công gần nhất (giây UNIX).\n# TYPE crucible_backup_last_success_timestamp gauge\ncrucible_backup_last_success_timestamp{target="%s"} %s\n' "$1" "$2" > "$tmp" &&
    mv "$tmp" "$METRICS_DIR/crucible_backup_$1.prom"; } 2>/dev/null; then
    log error "không ghi được chỉ số vào $METRICS_DIR"
  fi
}

prune() { # $1=tiền tố $2=số bản giữ; tên tệp theo thời gian nên thứ tự chữ là thứ tự thời gian
  mcli ls --json "crucible/$BACKUP_BUCKET/$1/" 2>/dev/null | sed -n 's/.*"key":"\([^"]*\)".*/\1/p' | sort -r |
    tail -n "+$(($2 + 1))" | while read -r key; do
      mcli rm --quiet "crucible/$BACKUP_BUCKET/$1/$key" >/dev/null && log info "xóa bản cũ $1/$key"
    done
}

# once [csdl...]: một lượt cho các CSDL (mặc định BACKUP_DATABASES); CSDL lỗi ghi vào FAILED để lượt thử lại chỉ chạy
# các CSDL đó, không dump lại CSDL đã thành công (bản theo giờ dồn dập sẽ đẩy bản cũ ra khỏi vòng xoay).
once() {
  dbs="${*:-$BACKUP_DATABASES}"
  FAILED=""
  if ! mcli mb --ignore-existing "crucible/$BACKUP_BUCKET" >/dev/null; then
    log error "không tới được kho đối tượng $S3_ENDPOINT"; FAILED="$dbs"; return 1
  fi
  ts="$(date -u +%Y%m%dT%H%M%SZ)"
  day="${ts%%T*}"
  failed=0
  for db in $dbs; do
    file="${TMPDIR:-/tmp}/$db.dump"
    if ! pg_dump -Fc -d "$db" -f "$file"; then
      log error "pg_dump $db thất bại"; failed=1; FAILED="$FAILED $db"; rm -f "$file"; continue
    fi
    if ! mcli cp --quiet "$file" "crucible/$BACKUP_BUCKET/hourly/$db/$ts.dump" >/dev/null; then
      log error "tải bản sao lưu $db thất bại"; failed=1; FAILED="$FAILED $db"; rm -f "$file"; continue
    fi
    if ! mcli stat "crucible/$BACKUP_BUCKET/daily/$db/$day.dump" >/dev/null 2>&1; then
      mcli cp --quiet "crucible/$BACKUP_BUCKET/hourly/$db/$ts.dump" "crucible/$BACKUP_BUCKET/daily/$db/$day.dump" >/dev/null ||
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
# Lượt lỗi (thường là kho đối tượng chưa sẵn sàng sau khi khởi động lại) thử lại sau BACKUP_RETRY giây thay vì chờ cả
# chu kỳ.
pending=""
while true; do
  # shellcheck disable=SC2086 # danh sách CSDL tách theo khoảng trắng
  if once $pending; then
    pending=""
    sleep "$BACKUP_INTERVAL"
  else
    pending="$FAILED"
    log error "lượt sao lưu có lỗi (${pending# }); thử lại các CSDL này sau $BACKUP_RETRY giây"
    sleep "$BACKUP_RETRY"
  fi
done
