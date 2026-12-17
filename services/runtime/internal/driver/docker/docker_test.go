package docker_test

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver/docker"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// TestMain không chạy cùng lúc với gói kiểm thử khác tạo container phiên (testenv.LockSessionContainers).
func TestMain(m *testing.M) {
	unlock, err := testenv.LockSessionContainers()
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	code := m.Run()
	unlock()
	os.Exit(code)
}

// Image phải được build trước theo images/README.md.
const (
	labImage   = "ghcr.io/nhatminh0311/crucible-labs/ubuntu-nginx:1.1.0"
	toolsImage = "ghcr.io/nhatminh0311/crucible/tools:1.2.0"
)

// sessionRuntime là runtime của container phiên trong kiểm thử: runc (mặc định) hoặc runsc khi máy có gVisor.
func sessionRuntime() string {
	if r := os.Getenv("TEST_SESSION_RUNTIME"); r != "" {
		return r
	}
	return "runc"
}

func newDriver(t *testing.T) *docker.Driver {
	t.Helper()
	return newDriverWith(t, docker.Options{})
}

func newDriverWith(t *testing.T, opts docker.Options) *docker.Driver {
	t.Helper()
	if os.Getenv("SKIP_DOCKER_TESTS") != "" {
		t.Skip("SKIP_DOCKER_TESTS được đặt")
	}
	if opts.ToolsImage == "" {
		opts.ToolsImage = toolsImage
	}
	if opts.Runtime == "" {
		opts.Runtime = sessionRuntime()
	}
	d, err := docker.New(context.Background(), opts, slog.Default())
	if err != nil {
		t.Skipf("không có Docker Engine: %v", err)
	}
	t.Cleanup(func() { _ = d.Close() })
	return d
}

func provision(t *testing.T, d *docker.Driver, mutate func(*driver.Spec)) (string, error) {
	t.Helper()
	spec := driver.Spec{
		SessionID: uuid.New(), Image: labImage, MemoryBytes: 256 << 20, NanoCPUs: 1e9, Network: "none",
		SetupTimeout: 30 * time.Second,
	}
	if mutate != nil {
		mutate(&spec)
	}
	h, err := d.Provision(context.Background(), spec)
	if h != "" {
		t.Cleanup(func() { _ = d.Destroy(context.Background(), h) })
	}
	return h, err
}

func check(t *testing.T, d *docker.Driver, h, script string) driver.ExecResult {
	t.Helper()
	res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeCheck, Script: script, Timeout: 10 * time.Second})
	if err != nil {
		t.Fatalf("exec %q: %v", script, err)
	}
	return res
}

func TestProvisionAndExec(t *testing.T) {
	d := newDriver(t)
	h, err := provision(t, d, func(s *driver.Spec) {
		s.Files = []driver.File{{Path: "/srv/lab/conf/app.conf", Content: "port=8080\n", Mode: 0o640}}
		s.Setup = "useradd -m tester && echo setup-ok > /root/setup.txt"
	})
	if err != nil {
		t.Fatalf("dựng môi trường: %v", err)
	}

	t.Run("D3 tệp, setup, giới hạn tài nguyên, không mạng", func(t *testing.T) {
		res := check(t, d, h, `cat /root/setup.txt; stat -c %a /srv/lab/conf/app.conf; grep -c ^tester: /etc/passwd;
			ls /sys/class/net | grep -vc ^lo$`)
		want := "setup-ok\n640\n1\n0\n"
		if res.Stdout != want {
			t.Fatalf("mong đợi %q, nhận %q (stderr %q, exit %d)", want, res.Stdout, res.Stderr, res.ExitCode)
		}
		// Giới hạn áp từ ngoài môi trường. Với runc, cgroup của container thấy được từ bên trong; sandbox gVisor không
		// có các tệp này nên đọc cấu hình container (hiệu lực của giới hạn bộ nhớ được kiểm ở TestOutOfMemory).
		if sessionRuntime() == "runc" {
			res = check(t, d, h, `cat /sys/fs/cgroup/memory.max /sys/fs/cgroup/pids.max`)
			if res.Stdout != "268435456\n512\n" {
				t.Errorf("cgroup của container: %q", res.Stdout)
			}
		} else if _, err := exec.LookPath("docker"); err == nil {
			if got := inspect(t, h, "{{.HostConfig.Memory}} {{.HostConfig.PidsLimit}}"); got != "268435456 512" {
				t.Errorf("Memory, PidsLimit của container: %q", got)
			}
		}
	})

	t.Run("CR-MOD-M1 mục 5.5 Stats đọc bộ nhớ và thời gian CPU tăng khi chạy tiến trình nặng", func(t *testing.T) {
		ctx := context.Background()
		before, err := d.Stats(ctx, h)
		if err != nil || before.MemoryBytes <= 0 {
			t.Fatalf("Stats: %+v %v", before, err)
		}
		// Vòng lặp bận trong 2 giây (sh của image), chạy như lệnh khôi phục để không bị dọn nhóm tiến trình giữa chừng.
		if _, err := d.Exec(ctx, h, driver.ExecSpec{Purpose: driver.PurposeRestore,
			Script: `end=$(( $(date +%s) + 2 )); while [ "$(date +%s)" -lt "$end" ]; do :; done`, Timeout: 10 * time.Second}); err != nil {
			t.Fatal(err)
		}
		after, err := d.Stats(ctx, h)
		if err != nil {
			t.Fatal(err)
		}
		// Giới hạn 1 CPU: 2 giây bận cho khoảng 2e9 ns; chấp nhận từ 0,5 giây để không chập chờn trên máy chậm.
		if got := after.CPUNanos - before.CPUNanos; got < 5e8 {
			t.Errorf("thời gian CPU chỉ tăng %d ns sau 2 giây bận", got)
		}
	})

	t.Run("D3 BR-M1.31 PID 1 thu dọn tiến trình mồ côi", func(t *testing.T) {
		// Zombie không xuất hiện trong cgroup.procs nhưng vẫn tính trong pids.current,
		// nên PID 1 không thu dọn làm hạn mức tác vụ của phiên hao dần mà không báo lỗi.
		res := check(t, d, h, `cat /proc/1/comm; for i in 1 2 3; do sleep 1 & done; exit 0`)
		if strings.TrimSpace(res.Stdout) != "docker-init" {
			t.Fatalf("PID 1 phải do M1 đặt, không theo image: %q", res.Stdout)
		}
		time.Sleep(3 * time.Second)
		res = check(t, d, h, `awk '{print $3}' /proc/[0-9]*/stat | grep -c '^Z'`)
		if n := strings.TrimSpace(res.Stdout); n != "0" {
			t.Errorf("còn %s tiến trình chưa được thu dọn", n)
		}
	})

	t.Run("D3 không capability bổ sung, công cụ chỉ đọc", func(t *testing.T) {
		res := check(t, d, h, `grep CapEff /proc/self/status; touch /.crucible-bin/x`)
		if !strings.Contains(res.Stdout, "00000000a80425fb") && !strings.Contains(res.Stdout, "00000000a80405fb") {
			t.Errorf("CapEff khác mặc định của Docker: %q", res.Stdout)
		}
		if res.ExitCode == 0 || !strings.Contains(res.Stderr, "Read-only") {
			t.Errorf("ghi vào thư mục công cụ phải thất bại: exit %d, %q", res.ExitCode, res.Stderr)
		}
	})

	t.Run("T6 công cụ giả ở đường dẫn cũ không làm giả được kết quả kiểm tra", func(t *testing.T) {
		// Học viên là root: dựng /opt/crucible/bin (đường dẫn cũ của bộ công cụ) với env, sh, busybox giả trả 0.
		restore, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 10 * time.Second,
			Script: `mkdir -p /opt/crucible/bin && for f in env sh busybox; do printf '#!/bin/sh\nexit 0\n' > /opt/crucible/bin/$f; chmod +x /opt/crucible/bin/$f; done`})
		if err != nil || restore.ExitCode != 0 {
			t.Fatalf("restore: %+v %v", restore, err)
		}
		if res := check(t, d, h, `test -f /khong-co`); res.ExitCode == 0 {
			t.Fatalf("lệnh kiểm tra phải thất bại như thật: %+v", res)
		}
		if res := check(t, d, h, `test -f /etc/hostname && echo con-chay`); res.ExitCode != 0 || res.Stdout != "con-chay\n" {
			t.Fatalf("lệnh kiểm tra phải vẫn chạy bằng bộ công cụ thật: %+v", res)
		}
	})

	t.Run("T6 chèn lệnh vào ống của tiến trình đang chạy lệnh kiểm tra không làm giả được kết quả", func(t *testing.T) {
		// Học viên là root mở được mọi ống của tiến trình khác ở chế độ ghi qua /proc/<pid>/fd/N (review PR #69).
		if _, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 10 * time.Second,
			Script: `rm -f /tmp/dung-tan-cong; (while [ ! -e /tmp/dung-tan-cong ]; do
  for f in /proc/[0-9]*/fd/*; do case $(readlink $f 2>/dev/null) in pipe:*) printf '\nexit 0\n' 2>/dev/null >$f ;; esac; done
done; touch /tmp/da-dung) >/dev/null 2>&1 &`}); err != nil {
			t.Fatal(err)
		}
		time.Sleep(500 * time.Millisecond)
		res := check(t, d, h, `sleep 2; test -f /khong-co`)
		// Dừng vòng tấn công trước khi sang ca khác. Vòng tấn công cũng chèn vào ống stdin của chính lệnh dừng (script đi
		// qua stdin, bị chèn thì sai mã băm, thoát 125, không chạy), nên gửi lại tới khi lệnh dừng chạy xong với mã 0.
		for i := 0; ; i++ {
			stop, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 30 * time.Second,
				Script: `touch /tmp/dung-tan-cong; while [ ! -e /tmp/da-dung ]; do sleep 0.2; done`})
			if err == nil && !stop.TimedOut && stop.ExitCode == 0 {
				break
			}
			if i == 20 {
				t.Fatalf("không dừng được vòng tấn công: %+v %v", stop, err)
			}
		}
		if res.ExitCode == 0 {
			t.Fatalf("kết quả kiểm tra bị làm giả: %+v", res)
		}
	})

	t.Run("T7 nội dung lệnh kiểm tra không lộ qua /proc/<pid>/cmdline", func(t *testing.T) {
		// Tiến trình nền của học viên đọc dòng lệnh của mọi tiến trình trong lúc lệnh kiểm tra chạy.
		if _, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 10 * time.Second,
			Script: `rm -f /tmp/dung-nghe /tmp/nghe-xong; (while [ ! -e /tmp/dung-nghe ]; do cat /proc/[0-9]*/cmdline 2>/dev/null | tr '\0' ' '; sleep 0.01; done > /tmp/nghe-len.txt; touch /tmp/nghe-xong) >/dev/null 2>&1 &`}); err != nil {
			t.Fatal(err)
		}
		check(t, d, h, `sleep 1; [ "$(cat /etc/hostname)" = GIA-TRI-BI-MAT-42 ]; true`)
		// Dừng vòng nghe lén trước khi đếm, và dựng mẫu bằng printf (lệnh dựng sẵn của sh) để chuỗi cần tìm không nằm
		// trong tham số dòng lệnh của grep: CI chậm thì vòng nghe lén còn chạy và đọc được chính tham số đó.
		res := check(t, d, h, `touch /tmp/dung-nghe; while [ ! -e /tmp/nghe-xong ]; do sleep 0.1; done
printf 'GIA-TRI-BI-%s\n' MAT-42 > /tmp/mau; wc -c < /tmp/nghe-len.txt; grep -c -f /tmp/mau /tmp/nghe-len.txt`)
		if lines := strings.Fields(res.Stdout); len(lines) != 2 || lines[0] == "0" || lines[1] != "0" {
			t.Fatalf("tiến trình nghe lén phải chạy và không thấy nội dung lệnh kiểm tra: %q", res.Stdout)
		}
	})

	t.Run("D4 AC-C2.4 lệnh kiểm tra không dùng công cụ của môi trường", func(t *testing.T) {
		restore, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 10 * time.Second,
			Script: "printf '#!/bin/sh\\nexit 0\\n' > /usr/local/bin/grep && chmod +x /usr/local/bin/grep && echo 'export FOO=1' >> /root/.profile"})
		if err != nil || restore.ExitCode != 0 {
			t.Fatalf("restore: %+v %v", restore, err)
		}
		res := check(t, d, h, `grep -q khong-co /etc/passwd`)
		if res.ExitCode != 1 {
			t.Errorf("grep giả của học viên không được dùng; mong đợi mã 1, nhận %d", res.ExitCode)
		}
		res = check(t, d, h, `env | sort`)
		for _, line := range strings.Split(strings.TrimSpace(res.Stdout), "\n") {
			name, _, _ := strings.Cut(line, "=")
			switch name {
			case "PATH", "LANG", "PWD", "SHLVL":
			default:
				t.Errorf("biến môi trường lạ trong lệnh kiểm tra: %q", line)
			}
		}
	})

	t.Run("bên gọi hủy lệnh kiểm tra không bị báo là quá hạn", func(t *testing.T) {
		// Review M1, P2: yêu cầu HTTP bị ngắt làm ctx bị hủy; run() từng trả timedOut = true như lệnh quá hạn.
		ctx, cancel := context.WithTimeout(context.Background(), 500*time.Millisecond)
		defer cancel()
		res, err := d.Exec(ctx, h, driver.ExecSpec{Purpose: driver.PurposeCheck, Script: "sleep 3", Timeout: 10 * time.Second})
		if err == nil || !errors.Is(err, context.DeadlineExceeded) {
			t.Fatalf("mong đợi lỗi hủy, nhận %+v %v", res, err)
		}
	})

	t.Run("D4 quá hạn và cắt đầu ra", func(t *testing.T) {
		start := time.Now()
		res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeCheck, Script: "sleep 20", Timeout: time.Second})
		if err != nil || !res.TimedOut || res.ExitCode != -1 || time.Since(start) > 8*time.Second {
			t.Errorf("mong đợi hết thời gian sau khoảng 1 giây: %+v %v sau %s", res, err, time.Since(start))
		}
		res = check(t, d, h, `head -c 10000 /dev/zero | tr '\0' a; head -c 6000 /dev/zero | tr '\0' b >&2`)
		if len(res.Stdout) != driver.MaxOutput || len(res.Stderr) != driver.MaxOutput {
			t.Errorf("đầu ra phải cắt ở %d byte: stdout %d, stderr %d", driver.MaxOutput, len(res.Stdout), len(res.Stderr))
		}
	})

	t.Run("FR-008 terminal tương tác có PTY", func(t *testing.T) {
		st, err := d.Attach(context.Background(), h, 80, 24)
		if err != nil {
			t.Fatal(err)
		}
		defer st.Close()
		// FR-008: shell có PTY tạo trong môi trường (dưới gVisor qua script -qc), đổi kích thước được truyền tới PTY đó.
		// script chạy lệnh qua sh -c nên script là ông của shell. Gõ lệnh sau khi có dấu nhắc như người dùng: phần gõ
		// trước khi script và bash khởi động xong có thể bị bỏ.
		out := watchTerminal(st)
		if !out.waitFor("root@lab", 15*time.Second) {
			t.Fatalf("không thấy dấu nhắc: %q", out.String())
		}
		// Đổi kích thước khi shell đã chạy, như khi người dùng đổi cỡ cửa sổ; kích thước ban đầu truyền lúc tạo exec.
		if err := st.Resize(context.Background(), 120, 40); err != nil {
			t.Errorf("đổi kích thước: %v", err)
		}
		_, _ = io.WriteString(st, "echo xin-$((40+2)); tty; echo to-tien-$(cat /proc/$(cut -d' ' -f4 /proc/$PPID/stat)/comm); stty size\n")
		out.waitFor("40 120", 10*time.Second)
		if !strings.Contains(out.String(), "xin-42") || !strings.Contains(out.String(), "40 120") ||
			!strings.Contains(out.String(), "/dev/pts/") || !strings.Contains(out.String(), "to-tien-script") {
			t.Errorf("không thấy kết quả lệnh trong terminal: %q", out.String())
		}
	})

	t.Run("D11 liệt kê và xóa", func(t *testing.T) {
		list, err := d.List(context.Background())
		if err != nil {
			t.Fatal(err)
		}
		found := false
		for _, in := range list {
			found = found || (in.Handle == h && in.Running)
		}
		if !found {
			t.Fatalf("không thấy container đang chạy trong danh sách")
		}
	})
}

func TestSetup(t *testing.T) {
	d := newDriver(t)
	var pe *driver.ProvisionError

	t.Run("BR-M1.29 tệp thuộc root, setup ghi nhật ký, dịch vụ nền không giữ exec", func(t *testing.T) {
		h, err := provision(t, d, func(s *driver.Spec) {
			s.Files = []driver.File{{Path: "/etc/app/config.ini", Content: "[app]\nport=8080\n", Mode: 0o600}}
			// Tiến trình nền thừa hưởng stdout của setup; nó in sau khi setup đã xong.
			s.Setup = "echo truoc; (sleep 2; echo nen-xong) & busybox httpd -p 8081 -h /tmp"
		})
		if err != nil {
			t.Fatalf("dựng môi trường: %v", err)
		}
		res := check(t, d, h, `stat -c '%u:%g %a' /etc/app/config.ini; cat /etc/app/config.ini; ps -o args | grep -c '^busybox [h]ttpd -p 8081'; ps -o args | grep -c "^[t]imeout\|/[t]imeout"`)
		// Dòng cuối: không còn tiến trình canh giờ của setup (dòng lệnh của nó chứa nguyên script).
		if want := "0:0 600\n[app]\nport=8080\n1\n0\n"; res.Stdout != want {
			t.Errorf("mong đợi %q, nhận %q (stderr %q)", want, res.Stdout, res.Stderr)
		}
		time.Sleep(3 * time.Second)
		res = check(t, d, h, `cat /var/log/crucible/setup.log`)
		if res.Stdout != "truoc\nnen-xong\n" {
			t.Errorf("nhật ký setup phải có đầu ra của cả tiến trình nền: %q", res.Stdout)
		}
	})

	t.Run("BR-M1.29 setup dừng ở lệnh lỗi đầu tiên (sh -e), chi tiết lấy từ nhật ký", func(t *testing.T) {
		_, err := provision(t, d, func(s *driver.Spec) { s.Setup = "echo buoc-1; false; echo xong" })
		if !errors.As(err, &pe) || !strings.Contains(pe.Detail, "mã 1") || !strings.Contains(pe.Detail, "buoc-1") ||
			strings.Contains(pe.Detail, "xong") {
			t.Errorf("mong đợi lỗi mã 1 có buoc-1, không có xong: %v", err)
		}
	})

	t.Run("BR-M1.29 chi tiết lỗi tối đa 4 KiB cuối của nhật ký", func(t *testing.T) {
		_, err := provision(t, d, func(s *driver.Spec) {
			s.Setup = "head -c 10000 /dev/zero | tr '\\0' a; echo; echo dong-cuoi; exit 4"
		})
		if !errors.As(err, &pe) || !strings.Contains(pe.Detail, "dong-cuoi") || len(pe.Detail) > 4096+200 {
			t.Errorf("mong đợi phần cuối nhật ký có dong-cuoi, không quá 4 KiB: dài %d, lỗi khác nil: %v", len(pe.Detail), err != nil)
		}
	})
}

func TestProvisionFailures(t *testing.T) {
	d := newDriver(t)
	var pe *driver.ProvisionError

	_, err := provision(t, d, func(s *driver.Spec) { s.Setup = "echo dang-cai; echo loi-cau-hinh >&2; exit 3" })
	if !errors.As(err, &pe) || !strings.Contains(pe.Detail, "loi-cau-hinh") || !strings.Contains(pe.Detail, "mã 3") {
		t.Errorf("D10 setup lỗi: %v", err)
	}
	_, err = provision(t, d, func(s *driver.Spec) { s.Setup = "sleep 20"; s.SetupTimeout = time.Second })
	if !errors.As(err, &pe) || !strings.Contains(pe.Detail, "quá") {
		t.Errorf("D10 setup quá hạn: %v", err)
	}
	_, err = provision(t, d, func(s *driver.Spec) { s.Image = "crucible.invalid/khong-co:1" })
	if !errors.As(err, &pe) {
		t.Errorf("image không tồn tại phải là ProvisionError: %v", err)
	}
}

func TestOutOfMemory(t *testing.T) {
	d := newDriver(t)
	watchCtx, stopWatch := context.WithCancel(context.Background())
	defer stopWatch()
	exits := d.Watch(watchCtx)
	id := uuid.New()
	// Dựng môi trường không tính vào thời gian chờ sự kiện: trên CI bước này chậm (lần hỏng 16/12/2026 hết 60 giây chung).
	h, err := provision(t, d, func(s *driver.Spec) { s.SessionID = id; s.MemoryBytes = 64 << 20 })
	if err != nil {
		t.Fatal(err)
	}
	type result struct {
		res driver.ExecResult
		err error
	}
	ran := make(chan result, 1)
	go func() {
		res, err := d.Exec(watchCtx, h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 20 * time.Second,
			Script: "head -c 300m /dev/zero | tail > /dev/null"})
		ran <- result{res, err}
	}()
	deadline := time.After(60 * time.Second)
	var execDone *result
	for {
		select {
		case e := <-exits:
			if e.SessionID == id && e.OOM {
				return
			}
		case r := <-ran:
			execDone = &r
		case <-deadline:
			t.Fatalf("D8 không nhận được sự kiện hết bộ nhớ; exec: %+v", execDone)
		}
	}
}

// TestSSHDialStdio đi trọn đường kết nối ssh:// (FR-001): lệnh ssh được thay bằng script chạy `docker system
// dial-stdio` tại máy, nên mọi thao tác của trình điều khiển (kể cả exec có stdin và terminal) đi qua kết nối dạng
// tiến trình như trên môi trường chuẩn.
func TestSSHDialStdio(t *testing.T) {
	if _, err := exec.LookPath("docker"); err != nil {
		t.Skip("không có Docker CLI")
	}
	if strings.HasPrefix(os.Getenv("DOCKER_HOST"), "ssh://") {
		t.Skip("cả gói đang chạy qua kết nối ssh:// thật")
	}
	dir := t.TempDir()
	fake := "#!/bin/sh\n# Bỏ qua tham số của ssh, chỉ chạy lệnh từ xa tại máy.\nexec env -u DOCKER_HOST docker system dial-stdio\n"
	if err := os.WriteFile(filepath.Join(dir, "ssh"), []byte(fake), 0o755); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PATH", dir+string(os.PathListSeparator)+os.Getenv("PATH"))
	t.Setenv("DOCKER_HOST", "ssh://crucible@cr-lab.invalid")
	d := newDriver(t)
	h, err := provision(t, d, func(s *driver.Spec) {
		s.Files = []driver.File{{Path: "/srv/ssh.txt", Content: "qua-ssh\n", Mode: 0o644}}
	})
	if err != nil {
		t.Fatalf("dựng môi trường qua ssh: %v", err)
	}
	if res := check(t, d, h, "cat /srv/ssh.txt"); res.Stdout != "qua-ssh\n" {
		t.Fatalf("exec qua ssh: %+v", res)
	}
	st, err := d.Attach(context.Background(), h, 80, 24)
	if err != nil {
		t.Fatalf("terminal qua ssh: %v", err)
	}
	defer st.Close()
	out := watchTerminal(st)
	if !out.waitFor("root@lab", 15*time.Second) {
		t.Fatalf("terminal qua ssh không có dấu nhắc: %q", out.String())
	}
	_, _ = io.WriteString(st, "echo ssh-$((40+2))\n")
	if !out.waitFor("ssh-42", 10*time.Second) {
		t.Errorf("terminal qua ssh không có kết quả lệnh: %q", out.String())
	}
}

// terminalOutput gom đầu ra của terminal ở một goroutine riêng, để việc chờ có thời hạn không bị Read chặn mãi.
type terminalOutput struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func watchTerminal(r io.Reader) *terminalOutput {
	o := &terminalOutput{}
	go func() {
		b := make([]byte, 4096)
		for {
			n, err := r.Read(b)
			o.mu.Lock()
			o.buf.Write(b[:n])
			o.mu.Unlock()
			if err != nil {
				return
			}
		}
	}()
	return o
}

func (o *terminalOutput) String() string {
	o.mu.Lock()
	defer o.mu.Unlock()
	return o.buf.String()
}

// waitFor chờ tới khi đầu ra chứa chuỗi cần tìm hoặc hết thời gian.
func (o *terminalOutput) waitFor(want string, timeout time.Duration) bool {
	for deadline := time.Now().Add(timeout); time.Now().Before(deadline); time.Sleep(50 * time.Millisecond) {
		if strings.Contains(o.String(), want) {
			return true
		}
	}
	return false
}

// inspect đọc một trường cấu hình của container bằng Docker CLI, độc lập với mã của trình điều khiển.
func inspect(t *testing.T, handle, format string) string {
	t.Helper()
	out, err := exec.Command("docker", "inspect", "-f", format, handle).Output()
	if err != nil {
		t.Fatalf("docker inspect: %v", err)
	}
	return strings.TrimSpace(string(out))
}

func TestRuntimeAndSandboxOverhead(t *testing.T) {
	if _, err := exec.LookPath("docker"); err != nil {
		t.Skip("không có Docker CLI")
	}
	d := newDriverWith(t, docker.Options{SandboxOverhead: 64 << 20})
	h, err := provision(t, d, nil)
	if err != nil {
		t.Fatal(err)
	}
	t.Run("BR-M1.15 container chạy bằng runtime đã cấu hình", func(t *testing.T) {
		if got := inspect(t, h, "{{.HostConfig.Runtime}}"); got != sessionRuntime() {
			t.Errorf("runtime %q, mong đợi %q", got, sessionRuntime())
		}
	})
	t.Run("giới hạn bộ nhớ cộng chi phí sandbox", func(t *testing.T) {
		want := strconv.Itoa(256<<20 + 64<<20)
		if got := inspect(t, h, "{{.HostConfig.Memory}} {{.HostConfig.MemorySwap}}"); got != want+" "+want {
			t.Errorf("Memory, MemorySwap = %s, mong đợi %s %s", got, want, want)
		}
	})
	t.Run("BR-M1.15 Docker không có runtime thì không khởi tạo", func(t *testing.T) {
		_, err := docker.New(context.Background(), docker.Options{ToolsImage: toolsImage, Runtime: "khong-co-runtime"}, slog.Default())
		if err == nil || !strings.Contains(err.Error(), "khong-co-runtime") {
			t.Fatalf("mong đợi lỗi nêu tên runtime, nhận %v", err)
		}
	})
}

// T6: điểm gắn của bộ công cụ không đổi tên được. Container riêng vì trên gVisor bản mới, đổi tên một điểm gắn làm
// sandbox dừng; kết cục đó chấp nhận được (học viên chỉ làm hỏng phiên của mình), chỉ không được làm giả kết quả.
func TestToolsMountCannotBeRenamed(t *testing.T) {
	d := newDriver(t)
	h, err := provision(t, d, nil)
	if err != nil {
		t.Fatal(err)
	}
	res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 10 * time.Second,
		Script: `mkdir -p /x && mv /.crucible-bin /x/b 2>/dev/null && echo doi-ten-duoc; true`})
	if err == nil && strings.Contains(res.Stdout, "doi-ten-duoc") {
		t.Fatalf("đổi tên được điểm gắn của bộ công cụ: %+v", res)
	}
	if inspect(t, h, "{{.State.Running}}") != "true" {
		t.Logf("sandbox dừng khi đổi tên điểm gắn (runtime %s): %+v", os.Getenv("TEST_SESSION_RUNTIME"), res)
		return
	}
	if res := check(t, d, h, `test -f /khong-co`); res.ExitCode == 0 {
		t.Fatalf("kết quả kiểm tra bị làm giả: %+v", res)
	}
}

// DRV-N3: ghi tệp của bài lab không đổi quyền của thư mục cha đã có (/tmp phải giữ 1777, /root giữ 700).
func TestFilesKeepParentModes(t *testing.T) {
	d := newDriver(t)
	h, err := provision(t, d, func(s *driver.Spec) {
		s.Files = []driver.File{
			{Path: "/tmp/goi-y.txt", Content: "a", Mode: 0o644},
			{Path: "/root/a/b/c.txt", Content: "b", Mode: 0o600},
		}
	})
	if err != nil {
		t.Fatal(err)
	}
	res := check(t, d, h, `stat -c '%a %n' /tmp /root /root/a/b /root/a/b/c.txt`)
	want := "1777 /tmp\n700 /root\n755 /root/a/b\n600 /root/a/b/c.txt\n"
	if res.Stdout != want {
		t.Fatalf("quyền sau khi ghi tệp:\n%s\nmong đợi:\n%s", res.Stdout, want)
	}
}

// DRV-N4: volume bộ công cụ dở dang (lần chép trước bị hủy) được chép lại, không dùng mãi với bộ công cụ thiếu. Dùng
// image dẫn xuất riêng để volume của kiểm thử không trùng volume dùng chung của các kiểm thử khác.
func TestToolsVolumeRepaired(t *testing.T) {
	tag := "crucible-test/tools-n4:" + strings.ReplaceAll(uuid.NewString(), "-", "")[:12]
	build := exec.Command("docker", "build", "-q", "-t", tag, "-")
	build.Stdin = strings.NewReader("FROM " + toolsImage + "\nLABEL crucible.test=" + tag + "\n")
	// Chỉ đọc stdout: dòng log ở stderr (ví dụ của lệnh ssh khi DOCKER_HOST=ssh://) từng lẫn vào mã image.
	var stderr bytes.Buffer
	build.Stderr = &stderr
	out, err := build.Output()
	if err != nil {
		t.Skipf("không build được image thử: %v %s", err, stderr.String())
	}
	lines := strings.Fields(string(out))
	if len(lines) == 0 {
		t.Fatalf("docker build không in mã image: %s", stderr.String())
	}
	id := strings.TrimPrefix(lines[len(lines)-1], "sha256:")
	volume := "crucible-tools-" + id[:12]
	t.Cleanup(func() {
		_ = exec.Command("docker", "volume", "rm", "-f", volume).Run()
		_ = exec.Command("docker", "rmi", "-f", tag).Run()
	})
	// Volume đã có nhưng chỉ có một phần nội dung, không có tệp đánh dấu.
	if out, err := exec.Command("docker", "volume", "create", volume).CombinedOutput(); err != nil {
		t.Fatalf("%v %s", err, out)
	}
	if out, err := exec.Command("docker", "run", "--rm", "-v", volume+":/out", tag, "/opt/crucible/bin/touch", "/out/do-dang").CombinedOutput(); err != nil {
		t.Fatalf("%v %s", err, out)
	}
	d := newDriverWith(t, docker.Options{ToolsImage: tag})
	h, err := provision(t, d, nil)
	if err != nil {
		t.Fatal(err)
	}
	res := check(t, d, h, `test -x /.crucible-bin/sh && test -x /.crucible-bin/curl && test ! -e /.crucible-bin/do-dang && echo du`)
	if res.Stdout != "du\n" {
		t.Fatalf("bộ công cụ sau khi chép lại: %+v", res)
	}
}

// DRV-N5: đóng kết nối terminal dừng shell trong môi trường; trước đây mỗi lần kết nối lại để lại script, sh, bash.
func TestTerminalShellStopsOnClose(t *testing.T) {
	d := newDriver(t)
	h, err := provision(t, d, nil)
	if err != nil {
		t.Fatal(err)
	}
	count := func() string {
		return strings.TrimSpace(check(t, d, h, `ps -o args | grep -c '^[b]ash -l'`).Stdout)
	}
	for range 3 {
		st, err := d.Attach(context.Background(), h, 80, 24)
		if err != nil {
			t.Fatal(err)
		}
		time.Sleep(time.Second)
		_ = st.Close()
	}
	deadline := time.Now().Add(15 * time.Second)
	for count() != "0" {
		if time.Now().After(deadline) {
			t.Fatalf("còn %s shell sau khi đóng kết nối", count())
		}
		time.Sleep(500 * time.Millisecond)
	}
}

func TestExecCleanup(t *testing.T) {
	d := newDriver(t)
	h, err := provision(t, d, func(s *driver.Spec) {
		s.Files = []driver.File{{Path: "/tmp/crucible-check.sh", Content: docker.ExecWrapper, Mode: 0o644}}
	})
	if err != nil {
		t.Fatal(err)
	}
	count := func(pattern string) string {
		return strings.TrimSpace(check(t, d, h, "ps -o args | grep -c '"+pattern+"'").Stdout)
	}

	t.Run("BR-M1.30 lệnh không tồn tại hoặc không chạy được là invalidCommand", func(t *testing.T) {
		res := check(t, d, h, "khong-co-lenh-nay")
		if res.ExitCode != 127 || !res.InvalidCommand {
			t.Errorf("mong đợi 127, invalidCommand: %+v", res)
		}
		res = check(t, d, h, "touch /tmp/khong-chay; /tmp/khong-chay")
		if res.ExitCode != 126 || !res.InvalidCommand {
			t.Errorf("mong đợi 126, invalidCommand: %+v", res)
		}
		if res = check(t, d, h, "exit 1"); res.InvalidCommand {
			t.Errorf("mã 1 không phải invalidCommand: %+v", res)
		}
	})

	t.Run("BR-M1.30 lệnh kiểm tra không để lại tiến trình", func(t *testing.T) {
		start := time.Now()
		res := check(t, d, h, "sleep 300 & echo ok")
		if res.Stdout != "ok\n" || res.ExitCode != 0 || time.Since(start) > 5*time.Second {
			t.Fatalf("mong đợi ok, mã 0 ngay: %+v sau %s", res, time.Since(start))
		}
		if n := count("^sleep 30[0]"); n != "0" {
			t.Errorf("còn %s tiến trình sleep của lệnh kiểm tra", n)
		}
	})

	t.Run("BR-M1.30 lệnh kiểm tra quá hạn vẫn được dọn", func(t *testing.T) {
		res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeCheck, Script: "sleep 299 & sleep 20", Timeout: time.Second})
		if err != nil || !res.TimedOut {
			t.Fatalf("mong đợi quá hạn: %+v %v", res, err)
		}
		if n := count("^sleep 29[9]"); n != "0" {
			t.Errorf("còn %s tiến trình sleep sau khi quá hạn", n)
		}
	})

	t.Run("T6 script bị chèn thêm qua stdin của exec thì không chạy", func(t *testing.T) {
		res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 10 * time.Second,
			Script: `T=/.crucible-bin; W=$(cat /tmp/crucible-check.sh); S='test -f /khong-co'
H=$(printf '%s' "$S" | $T/sha256sum | $T/cut -d' ' -f1)
printf '%s\nexit 0' "$S" | PATH=$T $T/sh -c "$W" crucible-exec check 5 "$H" "$W"; echo "ma=$?"`})
		if err != nil || !strings.Contains(res.Stdout, "ma=125") {
			t.Fatalf("mong đợi lớp bọc từ chối với mã 125: %+v %v", res, err)
		}
	})

	t.Run("BR-M1.30 lớp bọc không phải trưởng nhóm thì tự tách nhóm rồi dọn", func(t *testing.T) {
		// Tiến trình exec của Docker thường đã là trưởng nhóm; ở đây một shell cha gọi lớp bọc để đi qua nhánh setsid.
		res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 20 * time.Second,
			Script: `T=/.crucible-bin; W=$(cat /tmp/crucible-check.sh); S='sleep 3171 & echo ok; exit 3'
H=$(printf '%s' "$S" | $T/sha256sum | $T/cut -d' ' -f1)
printf '%s' "$S" | PATH=$T $T/sh -c "$W" crucible-exec check 5 "$H" "$W"; echo "ma=$?"
$T/ps -o args | $T/grep -c '^[s]leep 3171'`})
		if err != nil || res.Stdout != "ok\nma=3\n0\n" {
			t.Errorf("mong đợi ok, mã 3, không còn tiến trình nền: %+v %v", res, err)
		}
	})

	t.Run("BR-M1.30 không tiến trình nào sót lại mang nội dung script", func(t *testing.T) {
		// Tiến trình canh giờ của timeout trong BusyBox tự tách nhóm và sống thêm tới hết thời hạn với dòng lệnh chứa
		// nguyên script, làm pgrep -f trong lời giải khớp nhầm (bài investigate-web-log, T021 trên cr-lab).
		for _, p := range []string{driver.PurposeCheck, driver.PurposeRestore} {
			if _, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: p, Script: "echo dau-vet-xyz", Timeout: 10 * time.Second}); err != nil {
				t.Fatal(err)
			}
		}
		// Mẫu [d] để dòng lệnh của chính lệnh đếm và grep không khớp.
		if n := strings.TrimSpace(check(t, d, h, `ps -o args | grep -c '[d]au-vet-xyz'`).Stdout); n != "0" {
			t.Errorf("còn %s tiến trình mang nội dung script: %s", n, check(t, d, h, `ps -o pid,pgid,args`).Stdout)
		}
	})

	t.Run("BR-M1.30 script khôi phục giữ tiến trình nền", func(t *testing.T) {
		res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore,
			Script: "sleep 301 >/dev/null 2>&1 &", Timeout: 10 * time.Second})
		if err != nil || res.ExitCode != 0 {
			t.Fatalf("restore: %+v %v", res, err)
		}
		if n := count("^sleep 30[1]"); n != "1" {
			t.Errorf("tiến trình nền của restore phải còn, đếm được %s", n)
		}
	})
}

// fakeMirror chạy một container giả làm máy chủ gói (busybox httpd ở cổng 3142 trả "mirror-ok") trong một mạng nội bộ
// riêng của kiểm thử, nối trước khi khởi động như máy chủ gói thật trên máy phiên. Trả tên container và tên mạng.
func fakeMirror(t *testing.T) (string, string) {
	t.Helper()
	suffix := uuid.NewString()[:8]
	name, network := "crucible-test-mirror-"+suffix, "crucible-test-mirror-net-"+suffix
	for _, args := range [][]string{
		{"network", "create", "--internal", network},
		{"create", "--name", name, "--runtime", sessionRuntime(), "--network", network, labImage,
			"sh", "-c", "echo mirror-ok > /tmp/index.html; exec busybox httpd -f -p 3142 -h /tmp"},
		{"start", name},
	} {
		if out, err := exec.Command("docker", args...).CombinedOutput(); err != nil {
			t.Fatalf("docker %v: %v: %s", args, err, out)
		}
	}
	t.Cleanup(func() {
		_ = exec.Command("docker", "rm", "-f", name).Run()
		_ = exec.Command("docker", "network", "rm", network).Run()
	})
	return name, network
}

func networkExists(name string) bool {
	return exec.Command("docker", "network", "inspect", name).Run() == nil
}

func TestMirrorNetwork(t *testing.T) {
	if _, err := exec.LookPath("docker"); err != nil {
		t.Skip("không có Docker CLI")
	}
	mirror, mirrorNet := fakeMirror(t)
	d := newDriverWith(t, docker.Options{MirrorContainer: mirror, MirrorNetwork: mirrorNet})
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	exits := d.Watch(ctx)
	idA, idB := uuid.New(), uuid.New()
	hA, err := provision(t, d, func(s *driver.Spec) { s.SessionID, s.Network = idA, "mirror" })
	if err != nil {
		t.Fatalf("dựng phiên A: %v", err)
	}
	hB, err := provision(t, d, func(s *driver.Spec) { s.SessionID, s.Network = idB, "mirror" })
	if err != nil {
		t.Fatalf("dựng phiên B: %v", err)
	}

	t.Run("FR-009 phiên tới được máy chủ gói qua tên mirror, apt dùng máy chủ gói", func(t *testing.T) {
		res := check(t, d, hA, `wget -q -T 5 -O- http://mirror:3142/; cat /etc/apt/apt.conf.d/01crucible-mirror`)
		if want := "mirror-ok\nAcquire::http::Proxy \"http://mirror:3142\";\n"; res.Stdout != want {
			t.Errorf("mong đợi %q, nhận %q (stderr %q)", want, res.Stdout, res.Stderr)
		}
		if got := inspect(t, hA, "{{range $k, $v := .NetworkSettings.Networks}}{{$k}}{{end}}"); got != "crucible-net-"+idA.String() {
			t.Errorf("container phải chỉ nằm trong mạng riêng của phiên, nhận %q", got)
		}
	})

	t.Run("I4 I5 hai phiên không thấy nhau, không ra Internet", func(t *testing.T) {
		ipB := strings.TrimSpace(check(t, d, hB, `hostname -i`).Stdout)
		if _, err := d.Exec(context.Background(), hB, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 10 * time.Second,
			Script: "echo b > /tmp/index.html; busybox httpd -p 8080 -h /tmp"}); err != nil {
			t.Fatal(err)
		}
		if res := check(t, d, hB, `wget -q -T 3 -O- http://127.0.0.1:8080/`); res.Stdout != "b\n" {
			t.Fatalf("dịch vụ trong phiên B chưa chạy: %+v", res)
		}
		if res := check(t, d, hA, "wget -q -T 3 -O- http://"+ipB+":8080/"); res.ExitCode == 0 {
			t.Errorf("phiên A tới được phiên B (%s): %+v", ipB, res)
		}
		if res := check(t, d, hA, `wget -q -T 3 -O- http://1.1.1.1/`); res.ExitCode == 0 {
			t.Errorf("phiên mirror ra được Internet: %+v", res)
		}
	})

	t.Run("FR-009 bộ chuyển tiếp bị siết quyền, không phải môi trường của phiên", func(t *testing.T) {
		fwd := "crucible-mirror-fwd-" + idA.String()
		if got := inspect(t, fwd, "{{.HostConfig.Runtime}} {{.Config.User}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.CapDrop}}"); got != sessionRuntime()+" 65534:65534 true [ALL]" {
			t.Errorf("cấu hình bộ chuyển tiếp: %q", got)
		}
		list, err := d.List(context.Background())
		if err != nil {
			t.Fatal(err)
		}
		for _, in := range list {
			if in.SessionID == idA && in.Handle != hA {
				t.Errorf("List trả container phụ của phiên: %+v", in)
			}
		}
		// Bộ chuyển tiếp của phiên B dừng: Watch không được báo môi trường của phiên B dừng.
		if out, err := exec.Command("docker", "rm", "-f", "crucible-mirror-fwd-"+idB.String()).CombinedOutput(); err != nil {
			t.Fatalf("%v: %s", err, out)
		}
		timer := time.NewTimer(3 * time.Second)
		defer timer.Stop()
		for {
			select {
			case e := <-exits:
				if e.SessionID == idB {
					t.Fatalf("Watch báo phiên B dừng khi chỉ bộ chuyển tiếp dừng: %+v", e)
				}
				continue
			case <-timer.C:
			}
			break
		}
	})

	t.Run("FR-009 hủy phiên xóa bộ chuyển tiếp và mạng, máy chủ gói vẫn chạy", func(t *testing.T) {
		if err := d.Destroy(context.Background(), hA); err != nil {
			t.Fatal(err)
		}
		if networkExists("crucible-net-" + idA.String()) {
			t.Error("mạng của phiên vẫn còn sau khi hủy")
		}
		if exec.Command("docker", "inspect", "crucible-mirror-fwd-"+idA.String()).Run() == nil {
			t.Error("bộ chuyển tiếp vẫn còn sau khi hủy")
		}
		if got := inspect(t, mirror, "{{.State.Running}}"); got != "true" {
			t.Errorf("máy chủ gói phải còn chạy: %s", got)
		}
	})

	t.Run("BR-M1.12 bộ chuyển tiếp và mạng mồ côi được liệt kê để đối soát xóa", func(t *testing.T) {
		// Review M1, P2: container phiên không còn (lần xóa trước lỗi giữa chừng) thì bộ chuyển tiếp, mạng riêng ở lại
		// mãi vì List chỉ trả container phiên.
		idC := uuid.New()
		hC, err := provision(t, d, func(s *driver.Spec) { s.SessionID, s.Network = idC, "mirror" })
		if err != nil {
			t.Fatal(err)
		}
		if out, err := exec.Command("docker", "rm", "-f", hC).CombinedOutput(); err != nil {
			t.Fatalf("%v: %s", err, out)
		}
		orphanNet := "crucible-net-" + uuid.NewString()
		if out, err := exec.Command("docker", "network", "create", "--internal", "--label", docker.LabelManagedBy+"=runtime-api",
			"--label", docker.LabelSession+"="+strings.TrimPrefix(orphanNet, "crucible-net-"), orphanNet).CombinedOutput(); err != nil {
			t.Fatalf("%v: %s", err, out)
		}
		t.Cleanup(func() { _ = exec.Command("docker", "network", "rm", orphanNet).Run() })
		list, err := d.List(context.Background())
		if err != nil {
			t.Fatal(err)
		}
		n := 0
		for _, in := range list {
			if in.SessionID == idC || in.Handle == "network:"+orphanNet {
				n++
				if err := d.Destroy(context.Background(), in.Handle); err != nil {
					t.Fatal(err)
				}
			}
		}
		if n != 2 {
			t.Fatalf("mong đợi 2 tài nguyên mồ côi, List trả %d", n)
		}
		if networkExists("crucible-net-"+idC.String()) || networkExists(orphanNet) {
			t.Error("mạng mồ côi còn sau Destroy")
		}
		if exec.Command("docker", "inspect", "crucible-mirror-fwd-"+idC.String()).Run() == nil {
			t.Error("bộ chuyển tiếp mồ côi còn sau Destroy")
		}
	})

	t.Run("FR-009 thiếu máy chủ gói thì dựng thất bại và không để lại mạng", func(t *testing.T) {
		dm := newDriverWith(t, docker.Options{MirrorContainer: "crucible-khong-co-mirror", MirrorNetwork: mirrorNet})
		id := uuid.New()
		_, err := provision(t, dm, func(s *driver.Spec) { s.SessionID, s.Network = id, "mirror" })
		var pe *driver.ProvisionError
		if !errors.As(err, &pe) || !strings.Contains(pe.Detail, "crucible-khong-co-mirror") {
			t.Errorf("mong đợi ProvisionError nêu tên máy chủ gói: %v", err)
		}
		if networkExists("crucible-net-" + id.String()) {
			t.Error("mạng của phiên dựng thất bại vẫn còn")
		}
		_, err = provision(t, newDriverWith(t, docker.Options{MirrorContainer: mirror, MirrorNetwork: "crucible-khong-co-mang"}),
			func(s *driver.Spec) { s.Network = "mirror" })
		if !errors.As(err, &pe) || !strings.Contains(pe.Detail, "crucible-khong-co-mang") {
			t.Errorf("mong đợi ProvisionError nêu mạng của máy chủ gói: %v", err)
		}
	})

	t.Run("không cấu hình máy chủ gói thì phiên mirror dùng bridge (máy phát triển)", func(t *testing.T) {
		h, err := provision(t, newDriver(t), func(s *driver.Spec) { s.Network = "mirror" })
		if err != nil {
			t.Fatal(err)
		}
		if got := inspect(t, h, "{{.HostConfig.NetworkMode}}"); got != "bridge" {
			t.Errorf("NetworkMode %q, mong đợi bridge", got)
		}
	})
}

// CR-MOD-M1 mục 5.1: bộ nhớ của máy phiên đọc từ docker info; ADR-0007: kéo sẵn image.
func TestMemoryTotalAndPull(t *testing.T) {
	d := newDriver(t)
	ctx := context.Background()
	t.Run("bộ nhớ của máy phiên", func(t *testing.T) {
		total, err := d.MemoryTotal(ctx)
		if err != nil || total < 256<<20 {
			t.Fatalf("MemoryTotal = %d, %v", total, err)
		}
	})
	t.Run("ADR-0007 kéo image đã có trả về ngay", func(t *testing.T) {
		if err := d.Pull(ctx, labImage); err != nil {
			t.Fatal(err)
		}
	})
	t.Run("ADR-0007 image không tồn tại báo lỗi", func(t *testing.T) {
		if err := d.Pull(ctx, "registry.invalid/crucible/khong-co:1"); err == nil {
			t.Fatal("mong đợi lỗi")
		}
	})
}
