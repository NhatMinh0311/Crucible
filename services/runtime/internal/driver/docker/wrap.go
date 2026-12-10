package docker

import (
	"fmt"
	"strconv"
	"strings"
)

// setupLog là tệp nhật ký của setup trong môi trường (BR-M1.29).
const setupLog = "/var/log/crucible/setup.log"

// setupCommand chạy setup bằng /bin/sh -e của image (BR-M1.29). stdin lấy từ /dev/null, stdout và stderr ghi thêm vào
// setupLog: dịch vụ nền do script khởi động thừa hưởng ba bộ mô tả tệp này thay cho luồng của exec, nên lệnh exec trả
// về ngay khi script kết thúc (S4). Script được truyền làm tham số, không ghép vào chuỗi lệnh.
func setupCommand(script string) []string {
	return []string{"/bin/sh", "-c",
		`mkdir -p /var/log/crucible && exec /bin/sh -e -c "$1" setup </dev/null >>` + setupLog + ` 2>&1`,
		"crucible-setup", script}
}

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

// checkWrapper là script chạy bằng /opt/crucible/bin/sh để dọn tiến trình của lệnh kiểm tra (BR-M1.30). Tham số:
// $1 thời hạn (giây), $2 lệnh kiểm tra, $3 chính script này.
//
//  1. Lớp bọc phải là trưởng nhóm tiến trình. Nếu chưa phải thì tự chạy lại qua setsid; setsid không tạo tiến trình
//     con khi bên gọi chưa là trưởng nhóm, nên exec vẫn chờ đúng tiến trình này.
//  2. Lệnh chạy trong sh con có thời hạn; tiến trình nền của lệnh (kể cả qua nohup) thuộc cùng nhóm.
//  3. Khi lệnh kết thúc hoặc quá hạn, gửi KILL tới mọi tiến trình khác cùng nhóm (đọc trường pgrp trong /proc/<pid>/stat,
//     sau dấu ")" cuối để tên chương trình có dấu cách không làm lệch trường), lặp hai lượt để bắt tiến trình vừa fork.
//     PID của exec do Docker trả là PID ở máy, không dùng được bên trong sandbox gVisor, nên việc dọn làm ngay trong
//     môi trường. Tiến trình tự tách nhóm bằng setsid hoặc daemon không bị dọn (S4).
//  4. Thoát với mã của lệnh.
const checkWrapper = `pg() { s=$(cat /proc/$1/stat 2>/dev/null) || return 1; s=${s##*) }; set -- $s; echo "$3"; }
if [ "$(pg $$)" != "$$" ]; then exec setsid sh -c "$3" crucible-check "$1" "$2" "$3"; fi
timeout -s KILL "$1" sh -c "$2"
rc=$?
for round in 1 2; do
  for d in /proc/[0-9]*; do
    p=${d#/proc/}
    [ "$p" = "$$" ] && continue
    [ "$(pg "$p")" = "$$" ] && kill -KILL "$p" 2>/dev/null
  done
done
exit $rc`

// checkCommand chạy lệnh kiểm tra bằng bộ công cụ chỉ đọc, môi trường biến sạch (ADR-0011, AC-C2.4), trong lớp bọc
// checkWrapper.
func checkCommand(timeoutSecs int, script string) []string {
	return []string{toolsDir + "/env", "-i", "PATH=" + toolsDir, "LANG=C.UTF-8",
		toolsDir + "/sh", "-c", checkWrapper, "crucible-check", strconv.Itoa(timeoutSecs), script, checkWrapper}
}
