package docker

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/url"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"time"
)

// Moby client không hỗ trợ DOCKER_HOST dạng ssh:// (S1). Với lược đồ này, mỗi kết nối tới Docker Engine là một tiến
// trình `ssh -T -- <đích> docker system dial-stdio` của hệ thống; stdin, stdout của tiến trình là hai chiều của kết nối.
// Dùng ssh của hệ thống để dùng lại known_hosts, khóa và ~/.ssh/config của tài khoản chạy runtime-api.

type sshTarget struct {
	userHost string
	port     string
}

// parseSSHHost đọc DOCKER_HOST dạng ssh://[người dùng@]máy[:cổng].
func parseSSHHost(raw string) (sshTarget, error) {
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "ssh" {
		return sshTarget{}, fmt.Errorf("DOCKER_HOST %q không phải dạng ssh://[người dùng@]máy[:cổng]", raw)
	}
	host := u.Hostname()
	if host == "" || strings.HasPrefix(host, "-") || (u.Path != "" && u.Path != "/") || u.RawQuery != "" || u.Fragment != "" {
		return sshTarget{}, fmt.Errorf("DOCKER_HOST %q không phải dạng ssh://[người dùng@]máy[:cổng]", raw)
	}
	t := sshTarget{userHost: host}
	if u.User != nil && u.User.Username() != "" {
		if _, hasPass := u.User.Password(); hasPass || strings.HasPrefix(u.User.Username(), "-") {
			return sshTarget{}, fmt.Errorf("DOCKER_HOST %q: không ghi mật khẩu trong địa chỉ, dùng khóa SSH", raw)
		}
		t.userHost = u.User.Username() + "@" + host
	}
	if p := u.Port(); p != "" {
		if n, err := strconv.Atoi(p); err != nil || n < 1 || n > 65535 {
			return sshTarget{}, fmt.Errorf("DOCKER_HOST %q: cổng không hợp lệ", raw)
		}
		t.port = p
	}
	return t, nil
}

// args là tham số của ssh. BatchMode không hỏi mật khẩu; StrictHostKeyChecking từ chối máy có khóa lạ (CR-DOC-04 mục 3.4).
func (t sshTarget) args() []string {
	// ServerAlive phát hiện kết nối chết sau khoảng 45 giây thay vì chờ TCP hết hạn (15–30 phút), để lời gọi tới máy
	// phiên không treo vòng xử lý của runtime-api khi mất mạng (review M1). ConnectTimeout giới hạn lúc bắt tay.
	a := []string{"-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
		"-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3", "-o", "ConnectTimeout=10"}
	if t.port != "" {
		a = append(a, "-p", t.port)
	}
	return append(a, "--", t.userHost, "docker", "system", "dial-stdio")
}

func (t sshTarget) dial(ctx context.Context, _, _ string) (net.Conn, error) {
	return dialCommand(ctx, "ssh", t.args()...)
}

// dialCommand chạy lệnh và trả kết nối qua stdin, stdout của nó. ctx chỉ dùng khi khởi động: kết nối được giữ lại trong
// bể kết nối của HTTP client sau khi yêu cầu đầu tiên kết thúc, nên không gắn vòng đời tiến trình với ctx.
func dialCommand(ctx context.Context, name string, args ...string) (net.Conn, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	cmd := exec.Command(name, args...)
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return nil, err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return nil, err
	}
	c := &commandConn{cmd: cmd, stdin: stdin, stdout: stdout, stderr: &capped{max: 2048}, name: name}
	cmd.Stderr = c.stderr
	if err := cmd.Start(); err != nil {
		return nil, fmt.Errorf("chạy %s: %w", name, err)
	}
	return c, nil
}

type commandConn struct {
	cmd    *exec.Cmd
	stdin  io.WriteCloser
	stdout io.ReadCloser
	stderr *capped
	name   string

	waitOnce sync.Once
	waitErr  error
	closed   sync.Once
}

// wait chờ tiến trình kết thúc một lần; lỗi kèm stderr để thấy nguyên nhân (khóa máy, từ chối khóa, mất mạng).
func (c *commandConn) wait() error {
	c.waitOnce.Do(func() {
		if err := c.cmd.Wait(); err != nil {
			msg := strings.TrimSpace(c.stderr.String())
			c.waitErr = fmt.Errorf("%s kết thúc: %w: %s", c.name, err, msg)
		}
	})
	return c.waitErr
}

func (c *commandConn) Read(p []byte) (int, error) {
	n, err := c.stdout.Read(p)
	if errors.Is(err, io.EOF) {
		if werr := c.wait(); werr != nil {
			return n, werr
		}
	}
	return n, err
}

func (c *commandConn) Write(p []byte) (int, error) { return c.stdin.Write(p) }

// CloseWrite đóng stdin của tiến trình; dial-stdio chuyển thành nửa đóng tới Docker Engine (exec nhận EOF).
func (c *commandConn) CloseWrite() error { return c.stdin.Close() }

func (c *commandConn) Close() error {
	c.closed.Do(func() {
		_ = c.stdin.Close()
		if c.cmd.Process != nil {
			_ = c.cmd.Process.Kill()
		}
		_ = c.wait()
	})
	return nil
}

func (c *commandConn) LocalAddr() net.Addr  { return dummyAddr{} }
func (c *commandConn) RemoteAddr() net.Addr { return dummyAddr{} }

// Thời hạn đọc ghi không áp dụng cho ống của tiến trình; thời hạn của thao tác do ctx của từng yêu cầu quyết định.
func (c *commandConn) SetDeadline(time.Time) error      { return nil }
func (c *commandConn) SetReadDeadline(time.Time) error  { return nil }
func (c *commandConn) SetWriteDeadline(time.Time) error { return nil }

type dummyAddr struct{}

func (dummyAddr) Network() string { return "ssh" }
func (dummyAddr) String() string  { return "docker-dial-stdio" }
