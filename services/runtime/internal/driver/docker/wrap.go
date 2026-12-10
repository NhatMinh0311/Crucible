package docker

import (
	"fmt"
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
