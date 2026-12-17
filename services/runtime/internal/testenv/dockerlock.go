package testenv

import (
	"fmt"
	"os"
	"path/filepath"
	"syscall"
)

// LockSessionContainers giữ khóa tệp dùng chung giữa các gói kiểm thử tạo container phiên trên cùng Docker Engine.
// runtime-api trong kiểm thử e2e đối soát theo BR-M1.12 và xóa mọi container mang nhãn của Crucible không thuộc phiên
// của nó, gồm cả container của kiểm thử trình điều khiển chạy song song (go test chạy các gói song song). Gọi trong
// TestMain; hàm trả về hàm mở khóa.
func LockSessionContainers() (unlock func(), err error) {
	path := filepath.Join(os.TempDir(), "crucible-runtime-session-containers.lock")
	f, err := os.OpenFile(path, os.O_CREATE|os.O_RDWR, 0o600)
	if err != nil {
		return nil, fmt.Errorf("mở tệp khóa %s: %w", path, err)
	}
	if err := syscall.Flock(int(f.Fd()), syscall.LOCK_EX); err != nil {
		f.Close()
		return nil, fmt.Errorf("khóa %s: %w", path, err)
	}
	return func() {
		_ = syscall.Flock(int(f.Fd()), syscall.LOCK_UN)
		f.Close()
	}, nil
}
