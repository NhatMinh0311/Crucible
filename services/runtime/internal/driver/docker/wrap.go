package docker

import (
	"fmt"
	"strconv"
	"strings"
)

// setupLog là tệp nhật ký của setup trong môi trường (BR-M1.29).
const setupLog = "/var/log/crucible/setup.log"

// untarCommand giải nén luồng tar từ stdin vào gốc hệ thống tệp bằng tar của bộ công cụ; -o không giữ chủ sở hữu trong
// luồng nên tệp thuộc người dùng chạy lệnh (S1, CR-MOD-M1 mục 5.3).
func untarCommand() []string {
	return []string{toolsDir + "/tar", "-x", "-o", "-C", "/"}
}

// setupFailure ghép chi tiết lỗi của setup từ lý do và phần cuối nhật ký.
func setupFailure(reason, logTail string) string {
	if logTail = strings.TrimRight(logTail, "\n"); logTail == "" {
		logTail = "không có đầu ra"
	}
	return fmt.Sprintf("%s; nhật ký %s:\n%s", reason, setupLog, logTail)
}

// execWrapper chạy mọi lệnh exec trong môi trường (setup, CHECK, RESTORE) bằng /opt/crucible/bin/sh và tự canh thời hạn,
// không dùng timeout của BusyBox: tiến trình canh giờ của timeout tự tách nhóm và sống thêm tới hết thời hạn với dòng
// lệnh chứa nguyên script, làm pgrep -f khớp nhầm, thoát khỏi việc dọn nhóm và có thể giết nhầm PID đã được cấp lại
// (T021 trên cr-lab). Tham số: $1 chế độ (check, restore, setup), $2 thời hạn (giây), $3 script, $4 chính lớp bọc.
//
//  1. Chế độ check: lớp bọc phải là trưởng nhóm tiến trình; nếu chưa thì tự chạy lại qua setsid (setsid không tạo tiến
//     trình con khi bên gọi chưa là trưởng nhóm, nên exec vẫn chờ đúng tiến trình này).
//  2. Script chạy nền: check bằng sh của bộ công cụ; restore bằng /bin/sh và PATH của môi trường; setup bằng /bin/sh -e
//     với stdin /dev/null, stdout và stderr ghi thêm vào nhật ký (BR-M1.29).
//  3. Mỗi 50 ms đọc trạng thái của script trong /proc; hết thời hạn thì gửi KILL (mã 137).
//  4. Chế độ check: gửi KILL tới mọi tiến trình khác cùng nhóm (trường pgrp trong /proc/<pid>/stat, sau dấu ")" cuối để
//     tên chương trình có dấu cách không làm lệch trường), lặp hai lượt để bắt tiến trình vừa fork (BR-M1.30). PID của
//     exec do Docker trả là PID ở máy, không dùng được bên trong sandbox gVisor, nên việc dọn làm ngay trong môi trường.
//     Tiến trình tự tách nhóm bằng setsid hoặc daemon không bị dọn (S4).
//  5. Thoát với mã của script.
const execWrapper = `T=/opt/crucible/bin
pg() { read -r s 2>/dev/null </proc/$1/stat || return 1; s=${s##*) }; set -- $s; echo "$3"; }
if [ "$1" = check ] && [ "$(pg $$)" != "$$" ]; then exec $T/setsid $T/sh -c "$4" crucible-exec "$@"; fi
case $1 in
  check) $T/sh -c "$3" & ;;
  setup) $T/mkdir -p /var/log/crucible && /bin/sh -e -c "$3" setup </dev/null >>` + setupLog + ` 2>&1 & ;;
  *) /bin/sh -c "$3" & ;;
esac
c=$!
n=$(($2 * 20))
while :; do
  read -r s 2>/dev/null </proc/$c/stat || break
  case ${s##*) } in Z*) break ;; esac
  if [ $n -le 0 ]; then kill -KILL $c 2>/dev/null; break; fi
  $T/sleep 0.05
  n=$((n - 1))
done
wait $c
rc=$?
if [ "$1" = check ]; then
  for round in 1 2; do
    for d in /proc/[0-9]*; do
      p=${d#/proc/}
      [ "$p" = "$$" ] && continue
      [ "$(pg "$p")" = "$$" ] && kill -KILL "$p" 2>/dev/null
    done
  done
fi
exit $rc`

// Chế độ của execWrapper.
const (
	modeCheck   = "check"
	modeRestore = "restore"
	modeSetup   = "setup"
)

// execCommand trả lệnh exec chạy script trong execWrapper. Lệnh kiểm tra dùng môi trường biến sạch và bộ công cụ chỉ
// đọc (ADR-0011, AC-C2.4); restore và setup dùng môi trường biến của container.
func execCommand(mode string, timeoutSecs int, script string) []string {
	cmd := []string{toolsDir + "/sh", "-c", execWrapper, "crucible-exec", mode, strconv.Itoa(timeoutSecs), script, execWrapper}
	if mode == modeCheck {
		cmd = append([]string{toolsDir + "/env", "-i", "PATH=" + toolsDir, "LANG=C.UTF-8"}, cmd...)
	}
	return cmd
}
