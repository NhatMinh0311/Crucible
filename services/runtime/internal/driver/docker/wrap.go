package docker

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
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

// execWrapper chạy mọi lệnh exec trong môi trường (setup, CHECK, RESTORE) bằng sh của bộ công cụ tại toolsDir và tự canh
// thời hạn, không dùng timeout của BusyBox: tiến trình canh giờ của timeout tự tách nhóm và sống thêm tới hết thời hạn
// với dòng lệnh chứa nguyên script, làm pgrep -f khớp nhầm, thoát khỏi việc dọn nhóm và có thể giết nhầm PID đã được cấp
// lại (T021 trên cr-lab). Tham số: $1 chế độ (check, restore, setup), $2 thời hạn (giây), $3 mã băm SHA-256 của script,
// $4 chính lớp bọc. Script đọc từ stdin của exec, không nằm trong tham số, để học viên không đọc được lệnh kiểm tra, lời
// giải mẫu hay setup qua /proc/<pid>/cmdline hoặc ps (T7).
//
//  1. Chế độ check: lớp bọc phải là trưởng nhóm tiến trình; nếu chưa thì tự chạy lại qua setsid (setsid không tạo tiến
//     trình con khi bên gọi chưa là trưởng nhóm, nên exec vẫn chờ đúng tiến trình này).
//  2. Đọc hết script từ stdin và so mã băm với $3, script khác mã băm thì không chạy (mã 125); runtime-api thêm một dòng
//     muối ngẫu nhiên vào đầu script để mã băm trong tham số không cho đoán ngược nội dung. Bước này chặn việc chèn đơn
//     giản vào ống stdin của exec nhưng không bảo đảm toàn vẹn: học viên là root cùng uid dừng được lớp bọc và ghi đè
//     được các ống của nó, kể cả ống trả kết quả của sha256sum (CR-DOC-05 T6, rủi ro còn lại).
//  3. Chạy script nền. Check: eval trong shell con của lớp bọc với tham số vị trí rỗng, không qua ống nào, vì học viên mở
//     được ống của tiến trình đang chạy ở chế độ ghi (/proc/<pid>/fd/N) và chèn "exit 0" để làm giả kết quả (T6). Restore bằng /bin/sh và PATH
//     của môi trường; setup bằng /bin/sh -e với stdin /dev/null, stdout và stderr ghi thêm vào nhật ký (BR-M1.29); hai chế
//     độ này nạp script qua here-document ở bộ mô tả tệp 3 vì cần shell của môi trường, và không quyết định kết quả chấm.
//  4. Mỗi 50 ms đọc trạng thái của script trong /proc; hết thời hạn thì gửi KILL (mã 137).
//  5. Chế độ check: gửi KILL tới mọi tiến trình khác cùng nhóm (trường pgrp trong /proc/<pid>/stat, sau dấu ")" cuối để
//     tên chương trình có dấu cách không làm lệch trường), lặp hai lượt để bắt tiến trình vừa fork (BR-M1.30). PID của
//     exec do Docker trả là PID ở máy, không dùng được bên trong sandbox gVisor, nên việc dọn làm ngay trong môi trường.
//     Tiến trình tự tách nhóm bằng setsid hoặc daemon không bị dọn (S4).
//  6. Thoát với mã của script.
const execWrapper = `T=` + toolsDir + `
pg() { read -r s 2>/dev/null </proc/$1/stat || return 1; s=${s##*) }; set -- $s; echo "$3"; }
if [ "$1" = check ] && [ "$(pg $$)" != "$$" ]; then exec $T/setsid $T/sh -c "$4" crucible-exec "$@"; fi
s=$($T/cat)
if [ "$(printf '%s' "$s" | $T/sha256sum)" != "$3  -" ]; then
  echo "crucible-exec: nội dung script khác mã băm, không chạy" >&2
  exit 125
fi
case $1 in
  check) ( unset -f pg; unset T; set --; eval "$s" ) & ;;
  setup) $T/mkdir -p /var/log/crucible && /bin/sh -e -c '. /proc/self/fd/3' setup </dev/null >>` + setupLog + ` 2>&1 3<<CRUCIBLE_SCRIPT &
$s
CRUCIBLE_SCRIPT
  ;;
  *) /bin/sh -c '. /proc/self/fd/3' restore 3<<CRUCIBLE_SCRIPT &
$s
CRUCIBLE_SCRIPT
  ;;
esac
s=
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

// execCommand trả lệnh exec chạy execWrapper với script đã thêm muối (saltScript); nội dung script được ghi vào stdin của
// exec, chỉ mã băm nằm trong tham số. Lệnh kiểm tra dùng môi trường biến sạch và bộ công cụ chỉ đọc (ADR-0011, AC-C2.4);
// restore và setup dùng môi trường biến của container.
func execCommand(mode string, timeoutSecs int, script string) []string {
	cmd := []string{toolsDir + "/sh", "-c", execWrapper, "crucible-exec", mode, strconv.Itoa(timeoutSecs), scriptHash(script), execWrapper}
	if mode == modeCheck {
		cmd = append([]string{toolsDir + "/env", "-i", "PATH=" + toolsDir, "LANG=C.UTF-8"}, cmd...)
	}
	return cmd
}

// saltScript thêm một dòng chú thích ngẫu nhiên vào đầu script để mã băm trong tham số của exec không cho đoán ngược nội
// dung (T7).
func saltScript(script string) string {
	b := make([]byte, 16)
	_, _ = rand.Read(b)
	return "# crucible " + hex.EncodeToString(b) + "\n" + script
}

// scriptHash là mã băm của script theo cách lớp bọc tính: shell bỏ các dấu xuống dòng ở cuối khi đọc bằng $(cat).
func scriptHash(script string) string {
	sum := sha256.Sum256([]byte(strings.TrimRight(script, "\n")))
	return hex.EncodeToString(sum[:])
}

// scriptInput là stdin của exec mang nội dung script cho execWrapper.
func scriptInput(script string) io.Reader { return strings.NewReader(script) }
