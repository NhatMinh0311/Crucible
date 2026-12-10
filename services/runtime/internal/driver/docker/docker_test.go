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
	labImage   = "ghcr.io/crucible-project/crucible-labs/ubuntu-nginx:1.1.0"
	toolsImage = "ghcr.io/crucible-project/crucible/tools:1.0.0"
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
	opts.ToolsImage = toolsImage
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
			cat /sys/fs/cgroup/memory.max /sys/fs/cgroup/pids.max; ls /sys/class/net | grep -vc ^lo$`)
		want := "setup-ok\n640\n1\n268435456\n512\n0\n"
		if res.Stdout != want {
			t.Fatalf("mong đợi %q, nhận %q (stderr %q, exit %d)", want, res.Stdout, res.Stderr, res.ExitCode)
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
		res := check(t, d, h, `grep CapEff /proc/self/status; touch /opt/crucible/bin/x`)
		if !strings.Contains(res.Stdout, "00000000a80425fb") && !strings.Contains(res.Stdout, "00000000a80405fb") {
			t.Errorf("CapEff khác mặc định của Docker: %q", res.Stdout)
		}
		if res.ExitCode == 0 || !strings.Contains(res.Stderr, "Read-only") {
			t.Errorf("ghi vào thư mục công cụ phải thất bại: exit %d, %q", res.ExitCode, res.Stderr)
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
		if err := st.Resize(context.Background(), 120, 40); err != nil {
			t.Errorf("đổi kích thước: %v", err)
		}
		// FR-008: shell có PTY tạo trong môi trường (dưới gVisor qua script -qc), đổi kích thước được truyền tới PTY đó.
		// script chạy lệnh qua sh -c nên script là ông của shell.
		_, _ = io.WriteString(st, "echo xin-$((40+2)); tty; echo to-tien-$(cat /proc/$(cut -d' ' -f4 /proc/$PPID/stat)/comm); stty size\n")
		var out bytes.Buffer
		buf := make([]byte, 4096)
		deadline := time.Now().Add(10 * time.Second)
		for !strings.Contains(out.String(), "40 120") && time.Now().Before(deadline) {
			n, err := st.Read(buf)
			out.Write(buf[:n])
			if err != nil {
				break
			}
		}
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
		res := check(t, d, h, `stat -c '%u:%g %a' /etc/app/config.ini; cat /etc/app/config.ini; ps -o args | grep -c '^busybox [h]ttpd -p 8081'`)
		if want := "0:0 600\n[app]\nport=8080\n1\n"; res.Stdout != want {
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
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	exits := d.Watch(ctx)
	id := uuid.New()
	h, err := provision(t, d, func(s *driver.Spec) { s.SessionID = id; s.MemoryBytes = 64 << 20 })
	if err != nil {
		t.Fatal(err)
	}
	go func() {
		_, _ = d.Exec(ctx, h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 20 * time.Second,
			Script: "head -c 300m /dev/zero | tail > /dev/null"})
	}()
	for {
		select {
		case e := <-exits:
			if e.SessionID == id && e.OOM {
				return
			}
		case <-ctx.Done():
			t.Fatal("D8 không nhận được sự kiện hết bộ nhớ")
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
	_, _ = io.WriteString(st, "echo ssh-$((40+2))\n")
	if out := readUntil(st, "ssh-42", 10*time.Second); !strings.Contains(out, "ssh-42") {
		t.Errorf("terminal qua ssh không có kết quả lệnh: %q", out)
	}
}

// readUntil đọc luồng terminal tới khi gặp chuỗi cần tìm hoặc hết thời gian.
func readUntil(r io.Reader, want string, timeout time.Duration) string {
	var out bytes.Buffer
	buf := make([]byte, 4096)
	deadline := time.Now().Add(timeout)
	for !strings.Contains(out.String(), want) && time.Now().Before(deadline) {
		n, err := r.Read(buf)
		out.Write(buf[:n])
		if err != nil {
			break
		}
	}
	return out.String()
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

func TestExecCleanup(t *testing.T) {
	d := newDriver(t)
	h, err := provision(t, d, func(s *driver.Spec) {
		s.Files = []driver.File{{Path: "/tmp/crucible-check.sh", Content: docker.CheckWrapper, Mode: 0o644}}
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

	t.Run("BR-M1.30 lớp bọc không phải trưởng nhóm thì tự tách nhóm rồi dọn", func(t *testing.T) {
		// Tiến trình exec của Docker thường đã là trưởng nhóm; ở đây một shell cha gọi lớp bọc để đi qua nhánh setsid.
		res, err := d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Timeout: 20 * time.Second,
			Script: `T=/opt/crucible/bin; W=$(cat /tmp/crucible-check.sh)
PATH=$T $T/sh -c "$W" crucible-check 5 'sleep 3171 & echo ok; exit 3' "$W"; echo "ma=$?"
$T/ps -o args | $T/grep -c '^[s]leep 3171'`})
		if err != nil || res.Stdout != "ok\nma=3\n0\n" {
			t.Errorf("mong đợi ok, mã 3, không còn tiến trình nền: %+v %v", res, err)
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

// fakeMirror chạy một container giả làm máy chủ gói: busybox httpd ở cổng 3142 trả "mirror-ok".
func fakeMirror(t *testing.T) string {
	t.Helper()
	name := "crucible-test-mirror-" + uuid.NewString()[:8]
	out, err := exec.Command("docker", "run", "-d", "--rm", "--name", name, "--runtime", sessionRuntime(), labImage,
		"sh", "-c", "echo mirror-ok > /tmp/index.html; exec busybox httpd -f -p 3142 -h /tmp").CombinedOutput()
	if err != nil {
		t.Fatalf("chạy máy chủ gói giả: %v: %s", err, out)
	}
	t.Cleanup(func() { _ = exec.Command("docker", "rm", "-f", name).Run() })
	return name
}

func networkExists(name string) bool {
	return exec.Command("docker", "network", "inspect", name).Run() == nil
}

func TestMirrorNetwork(t *testing.T) {
	if _, err := exec.LookPath("docker"); err != nil {
		t.Skip("không có Docker CLI")
	}
	mirror := fakeMirror(t)
	d := newDriverWith(t, docker.Options{MirrorContainer: mirror})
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

	t.Run("FR-009 hủy phiên xóa mạng, máy chủ gói vẫn chạy", func(t *testing.T) {
		if err := d.Destroy(context.Background(), hA); err != nil {
			t.Fatal(err)
		}
		if networkExists("crucible-net-" + idA.String()) {
			t.Error("mạng của phiên vẫn còn sau khi hủy")
		}
		if got := inspect(t, mirror, "{{.State.Running}}"); got != "true" {
			t.Errorf("máy chủ gói phải còn chạy: %s", got)
		}
	})

	t.Run("FR-009 thiếu máy chủ gói thì dựng thất bại và không để lại mạng", func(t *testing.T) {
		dm := newDriverWith(t, docker.Options{MirrorContainer: "crucible-khong-co-mirror"})
		id := uuid.New()
		_, err := provision(t, dm, func(s *driver.Spec) { s.SessionID, s.Network = id, "mirror" })
		var pe *driver.ProvisionError
		if !errors.As(err, &pe) || !strings.Contains(pe.Detail, "crucible-khong-co-mirror") {
			t.Errorf("mong đợi ProvisionError nêu tên máy chủ gói: %v", err)
		}
		if networkExists("crucible-net-" + id.String()) {
			t.Error("mạng của phiên dựng thất bại vẫn còn")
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
