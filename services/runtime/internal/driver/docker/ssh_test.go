package docker

import (
	"context"
	"io"
	"reflect"
	"strings"
	"testing"
	"time"
)

func TestParseSSHHost(t *testing.T) {
	cases := []struct {
		in   string
		want []string
	}{
		{"ssh://crucible@cr-lab", []string{"-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
			"-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3", "-o", "ConnectTimeout=10",
			"--", "crucible@cr-lab", "docker", "system", "dial-stdio"}},
		{"ssh://crucible@10.77.0.20:2222", []string{"-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
			"-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3", "-o", "ConnectTimeout=10",
			"-p", "2222", "--", "crucible@10.77.0.20", "docker", "system", "dial-stdio"}},
		{"ssh://cr-lab", []string{"-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
			"-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3", "-o", "ConnectTimeout=10",
			"--", "cr-lab", "docker", "system", "dial-stdio"}},
	}
	for _, c := range cases {
		target, err := parseSSHHost(c.in)
		if err != nil {
			t.Fatalf("%s: %v", c.in, err)
		}
		if got := target.args(); !reflect.DeepEqual(got, c.want) {
			t.Errorf("%s:\n nhận %q\n mong %q", c.in, got, c.want)
		}
	}
	// Đường dẫn, tham số truy vấn hoặc thiếu máy đều là cấu hình sai; tên máy bắt đầu bằng "-" có thể bị ssh hiểu là tùy chọn.
	for _, bad := range []string{"ssh://", "ssh://crucible@", "ssh://cr-lab/docker", "ssh://cr-lab?x=1", "ssh://-oProxyCommand=x", "ssh://cr-lab:abc"} {
		if _, err := parseSSHHost(bad); err == nil {
			t.Errorf("%s phải báo lỗi", bad)
		}
	}
}

func TestCommandConn(t *testing.T) {
	t.Run("ghi, đóng chiều ghi, đọc lại", func(t *testing.T) {
		conn, err := dialCommand(context.Background(), "cat")
		if err != nil {
			t.Fatal(err)
		}
		defer conn.Close()
		if _, err := io.WriteString(conn, "xin chào"); err != nil {
			t.Fatal(err)
		}
		if err := conn.(interface{ CloseWrite() error }).CloseWrite(); err != nil {
			t.Fatal(err)
		}
		got, err := io.ReadAll(conn)
		if err != nil || string(got) != "xin chào" {
			t.Fatalf("nhận %q, %v", got, err)
		}
	})

	t.Run("Close dừng tiến trình", func(t *testing.T) {
		conn, err := dialCommand(context.Background(), "sleep", "60")
		if err != nil {
			t.Fatal(err)
		}
		done := make(chan error, 1)
		go func() { done <- conn.Close() }()
		select {
		case <-done:
		case <-time.After(5 * time.Second):
			t.Fatal("Close không dừng được tiến trình")
		}
		if _, err := conn.Read(make([]byte, 1)); err == nil {
			t.Error("đọc sau Close phải báo lỗi")
		}
	})

	t.Run("lỗi của lệnh có nội dung stderr", func(t *testing.T) {
		conn, err := dialCommand(context.Background(), "sh", "-c", "echo 'Host key verification failed.' >&2; exit 255")
		if err != nil {
			t.Fatal(err)
		}
		defer conn.Close()
		_, err = io.ReadAll(conn)
		if err == nil || !strings.Contains(err.Error(), "Host key verification failed") {
			t.Fatalf("mong đợi lỗi kèm stderr, nhận %v", err)
		}
	})

	t.Run("ctx đã hủy thì không chạy lệnh", func(t *testing.T) {
		ctx, cancel := context.WithCancel(context.Background())
		cancel()
		if _, err := dialCommand(ctx, "cat"); err == nil {
			t.Fatal("mong đợi lỗi khi ctx đã hủy")
		}
	})
}
