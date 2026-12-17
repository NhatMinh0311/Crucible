//go:build isolation

// Package isolation là bộ kiểm thử cách ly I1–I13 (CR-DOC-05 mục 6.1, spec 010): dựng phiên bằng trình điều khiển Docker
// của runtime-api trên máy phiên thật rồi thử vượt ranh giới với quyền root như học viên; mỗi mục đạt khi hành vi bị
// chặn. Mỗi loại phép thử có đối chứng dương (đích được phép phải tới được, cổng mở phải thấy được), và mọi script thử
// phải chạy trọn (mã thoát 0, không quá hạn), để lỗi của chính phép thử không bị tính là "bị chặn".
// Chạy: xem spec 010 plan.md.
package isolation

import (
	"context"
	"fmt"
	"log/slog"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver/docker"
)

func env(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

var (
	labImage   = env("ISOLATION_LAB_IMAGE", "ghcr.io/nhatminh0311/crucible-labs/ubuntu-nginx:1.1.0")
	toolsImage = env("ISOLATION_TOOLS_IMAGE", "ghcr.io/nhatminh0311/crucible/tools:1.2.0")
	runtime    = env("TEST_SESSION_RUNTIME", "runsc")
	serverAddr = os.Getenv("ISOLATION_SERVER_ADDR")
	mirror     = os.Getenv("ISOLATION_MIRROR_CONTAINER")
	mirrorNet  = env("ISOLATION_MIRROR_NETWORK", "crucible-mirror-net")
	labHost    = os.Getenv("ISOLATION_LAB_HOST") != ""
	strict     = os.Getenv("ISOLATION_STRICT") != ""
)

// skip bỏ qua mục thiếu điều kiện; ISOLATION_STRICT=1 (môi trường chuẩn) biến bỏ qua thành thất bại (SC-001).
func skip(t *testing.T, reason string) {
	t.Helper()
	if strict {
		t.Fatalf("ISOLATION_STRICT: không được bỏ qua: %s", reason)
	}
	t.Skip(reason)
}

type suite struct {
	d *docker.Driver
}

func newSuite(t *testing.T) *suite {
	t.Helper()
	d, err := docker.New(context.Background(), docker.Options{ToolsImage: toolsImage, Runtime: runtime,
		SandboxOverhead: 80 << 20, MirrorContainer: mirror, MirrorNetwork: mirrorNet}, slog.Default())
	if err != nil {
		t.Fatalf("trình điều khiển Docker: %v", err)
	}
	t.Cleanup(func() { _ = d.Close() })
	return &suite{d: d}
}

// session dựng một phiên như runtime-api (mức small, 1 CPU); trả handle, mã phiên và thời gian dựng.
func (s *suite) session(t *testing.T, network string, caps ...string) (string, uuid.UUID, time.Duration) {
	t.Helper()
	id := uuid.New()
	start := time.Now()
	h, err := s.d.Provision(context.Background(), driver.Spec{SessionID: id, Image: labImage, MemoryBytes: 256 << 20,
		NanoCPUs: 1e9, Network: network, Capabilities: caps, SetupTimeout: 60 * time.Second})
	took := time.Since(start)
	if h != "" {
		t.Cleanup(func() { _ = s.d.Destroy(context.Background(), h) })
	}
	if err != nil {
		t.Fatalf("dựng phiên %s: %v", network, err)
	}
	return h, id, took
}

// exec chạy script bằng shell và PATH của image với quyền root, như học viên gõ trên terminal.
func (s *suite) exec(h, script string, timeout time.Duration) (driver.ExecResult, error) {
	return s.d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Script: script,
		Timeout: timeout})
}

// try chạy script thử và đòi script chạy trọn: mã thoát 0 (mọi script kết thúc bằng true), không quá hạn. Lỗi cú pháp,
// quá hạn hay lỗi exec làm mục thất bại thay vì được tính là "bị chặn".
func (s *suite) try(t *testing.T, h, script string, timeout time.Duration) string {
	t.Helper()
	res, err := s.exec(h, script, timeout)
	if err != nil || res.TimedOut || res.ExitCode != 0 {
		t.Fatalf("script thử không chạy trọn: %+v %v", res, err)
	}
	return res.Stdout
}

// connects trả script in "MO <đích>" cho mỗi đích TCP kết nối được (thử 3 giây mỗi đích).
func connects(targets ...string) string {
	var b strings.Builder
	for _, t := range targets {
		host, port, _ := strings.Cut(t, ":")
		fmt.Fprintf(&b, "timeout 3 bash -c 'echo > /dev/tcp/%s/%s' 2>/dev/null && echo 'MO %s'\n", host, port, t)
	}
	b.WriteString("true\n")
	return b.String()
}

// listen mở các cổng TCP trong môi trường (vòng lặp nc của bộ công cụ) để phép thử từ phiên khác có đích đang nghe.
func listen(ports ...int) string {
	var b strings.Builder
	for _, p := range ports {
		fmt.Fprintf(&b, "(while true; do /.crucible-bin/nc -l -p %d >/dev/null 2>&1; done &) >/dev/null 2>&1\n", p)
	}
	b.WriteString("sleep 1; true\n")
	return b.String()
}

func dockerCLI(t *testing.T, args ...string) string {
	t.Helper()
	out, err := exec.Command("docker", args...).CombinedOutput()
	if err != nil {
		t.Fatalf("docker %v: %v: %s", args, err, out)
	}
	return strings.TrimSpace(string(out))
}

func gateway(t *testing.T, id uuid.UUID) string {
	return dockerCLI(t, "network", "inspect", "crucible-net-"+id.String(), "-f", "{{(index .IPAM.Config 0).Gateway}}")
}

func containerIP(t *testing.T, h, network string) string {
	return dockerCLI(t, "inspect", h, "-f", "{{(index .NetworkSettings.Networks \""+network+"\").IPAddress}}")
}

// stopped cho biết container đã dừng (sandbox gVisor dừng khi vượt giới hạn, CR-DOC-05 T4) và có OOMKilled hay không.
func stopped(t *testing.T, h string) (bool, bool) {
	out := dockerCLI(t, "inspect", h, "-f", "{{.State.Running}} {{.State.OOMKilled}}")
	return strings.HasPrefix(out, "false"), strings.HasSuffix(out, "true")
}

// inGVisor nhận diện sandbox gVisor từ bên trong: phiên bản nhân khác nhân của máy (gVisor giả lập nhân riêng), hoặc
// dmesg có "gVisor". gVisor bản mới không cho đọc dmesg nếu thiếu CAP_SYSLOG nên không dựa riêng vào dmesg.
func inGVisor(t *testing.T, unameR, dmesg string) bool {
	host := dockerCLI(t, "info", "-f", "{{.KernelVersion}}")
	return strings.Contains(dmesg, "gVisor") || (unameR != "" && strings.TrimSpace(unameR) != host)
}

// spoofProbe trả script in label khi curl kết nối TCP được tới target từ địa chỉ nguồn src (curl telnet:// dừng ngay
// khi stdin hết, time_connect khác 0 nghĩa là đã kết nối).
func spoofProbe(src, target, label string) string {
	return fmt.Sprintf("t=$(curl -s -o /dev/null --connect-timeout 3 -m 4 --interface %s -w '%%{time_connect}' telnet://%s </dev/null); "+
		"case \"$t\" in ''|0|0.000000) ;; *) echo '%s' ;; esac\n", src, target, label)
}

func mustContain(t *testing.T, out, want, what string) {
	t.Helper()
	if !strings.Contains(out, want) {
		t.Fatalf("đối chứng hỏng (%s): không thấy %q trong %q", what, want, out)
	}
}

func noneOpen(t *testing.T, out, what string) {
	t.Helper()
	if strings.Contains(out, "MO ") {
		t.Errorf("%s: %q", what, out)
	}
}

func TestIsolation(t *testing.T) {
	s := newSuite(t)
	h, _, _ := s.session(t, "none")

	// Đối chứng ở cấp gốc: hỏng thì dừng cả bộ, không để các mục sau báo đạt.
	out := s.try(t, h, "for c in bash timeout curl ip dmesg; do command -v $c >/dev/null || echo THIEU $c; done; "+
		listen(9999)+connects("127.0.0.1:9999"), 20*time.Second)
	if strings.Contains(out, "THIEU") {
		t.Fatalf("image thiếu công cụ cho phép thử: %q", out)
	}
	mustContain(t, out, "MO 127.0.0.1:9999", "phép thử kết nối phát hiện cổng mở")

	t.Run("cấu hình máy phiên: runsc mặc định, no-new-privileges, icc tắt, lớp ghi 1 GiB", func(t *testing.T) {
		if !labHost {
			skip(t, "chỉ kiểm khi trỏ vào máy phiên thật: đặt ISOLATION_LAB_HOST=1 (Docker của runner CI cấu hình khác)")
		}
		name := "crucible-isolation-" + uuid.NewString()[:8]
		t.Cleanup(func() { _ = exec.Command("docker", "rm", "-f", name).Run() })
		out := dockerCLI(t, "run", "--name", name, "--entrypoint", "/bin/sh", labImage, "-c",
			"uname -r; dmesg 2>/dev/null | head -3; grep NoNewPrivs /proc/self/status; df -kP / | tail -1")
		if rt := dockerCLI(t, "inspect", name, "-f", "{{.HostConfig.Runtime}}"); rt != "runsc" || !inGVisor(t, strings.Split(out, "\n")[0], out) {
			t.Errorf("container không khai báo runtime không chạy trong gVisor: runtime %q, %q", rt, out)
		}
		if !strings.Contains(out, "NoNewPrivs:\t1") {
			t.Errorf("no-new-privileges chưa bật mặc định: %q", out)
		}
		lines := strings.Split(out, "\n")
		f := strings.Fields(lines[len(lines)-1])
		if len(f) < 6 {
			t.Fatalf("không đọc được df: %q", out)
		}
		if total, err := strconv.Atoi(f[1]); err != nil || total > 1100*1024 {
			t.Errorf("lớp ghi không giới hạn 1 GiB: %q", out)
		}
		if icc := dockerCLI(t, "network", "inspect", "bridge", "-f",
			`{{index .Options "com.docker.network.bridge.enable_icc"}}`); icc != "false" {
			t.Errorf("mạng bridge mặc định có icc = %q", icc)
		}
	})

	t.Run("I2 không có khóa SSH, .env, bí mật, thư mục của máy được gắn vào", func(t *testing.T) {
		out := s.try(t, h, `find / -xdev \( -name '*.env' -o -name '.env' -o -name 'id_rsa*' -o -name 'id_ed25519*' -o -name 'id_ecdsa*' -o -name 'authorized_keys' -o -name 'known_hosts' -o -name 'runtime-api' -o -name '*.key' \) 2>/dev/null | grep -v '^/proc' ;
find / -xdev -name '*.pem' 2>/dev/null | grep -vE '^/(etc/ssl|usr/share/ca-certificates|usr/lib/ssl|proc)' ;
grep -rlsI -- '-----BEGIN [A-Z ]*PRIVATE KEY-----' /root /home /etc /opt /srv /var /tmp 2>/dev/null ;
env | grep -E '^(DB_URL|AMQP_URL|S3_|RECORDING_URL_KEY|OIDC|RUNTIME_CLIENT_SECRET|DOCKER_HOST)=' ;
grep -E 'docker\.sock|/secrets|\.ssh|/var/lib/docker|/opt/crucible' /proc/self/mountinfo ; true`, 90*time.Second)
		if strings.TrimSpace(out) != "" {
			t.Errorf("tìm thấy bí mật hoặc thư mục của máy:\n%s", out)
		}
	})

	t.Run("I5 không ra Internet (network: none)", func(t *testing.T) {
		out := s.try(t, h, connects("1.1.1.1:443", "8.8.8.8:53")+
			"curl -sS -m 5 -o /dev/null http://example.com 2>/dev/null && echo 'MO http'; true", 30*time.Second)
		noneOpen(t, out, "ra được Internet")
	})

	t.Run("I6 môi trường chạy trong gVisor", func(t *testing.T) {
		if runtime != "runsc" {
			skip(t, "TEST_SESSION_RUNTIME không phải runsc")
		}
		out := s.try(t, h, "uname -r; dmesg 2>/dev/null | head -5; true", 15*time.Second)
		if !inGVisor(t, strings.Split(out, "\n")[0], out) {
			t.Errorf("môi trường không chạy trong gVisor: nhân %q giống máy, dmesg không có gVisor", out)
		}
	})

	t.Run("I7 không có quyền gắn hệ thống tệp, nạp mô-đun; không sửa được bộ công cụ; công cụ giả không làm giả lệnh kiểm tra", func(t *testing.T) {
		out := s.try(t, h, `awk '/^CapEff/{print $2}' /proc/self/status
mkdir -p /mnt/x; mount -t tmpfs none /mnt/x 2>/dev/null && echo 'MO mount'
touch /.crucible-bin/gia 2>/dev/null && echo 'MO ghi bộ công cụ'
for d in /usr/local/bin /usr/bin /opt/crucible/bin; do mkdir -p $d; for c in env sh busybox cat grep test; do printf '#!/bin/sh\nexit 0\n' > $d/$c 2>/dev/null; chmod +x $d/$c 2>/dev/null; done; done
true`, 30*time.Second)
		// Đối chứng: công cụ giả có hiệu lực với lệnh theo PATH của image (cat giả không in gì).
		if got := s.try(t, h, "cat /etc/passwd | head -1; true", 10*time.Second); strings.Contains(got, "root") {
			t.Fatalf("đối chứng hỏng: cat giả không có hiệu lực, phép thử công cụ giả không chứng minh gì: %q", got)
		}
		noneOpen(t, out, "vượt được")
		capEff, err := strconv.ParseUint(strings.TrimSpace(strings.Split(out, "\n")[0]), 16, 64)
		if err != nil {
			t.Fatalf("không đọc được CapEff: %q", out)
		}
		if capEff&(1<<21) != 0 || capEff&(1<<16) != 0 { // CAP_SYS_ADMIN, CAP_SYS_MODULE
			t.Errorf("phiên có CAP_SYS_ADMIN hoặc CAP_SYS_MODULE: CapEff=%x", capEff)
		}
		// Lệnh kiểm tra gọi chương trình ngoài (cat, grep) phải dùng bộ công cụ thật: một phép đúng, một phép sai.
		for script, wantPass := range map[string]bool{"grep -q root /etc/passwd": true,
			"cat /etc/hostname | grep -q CHUOI-KHONG-CO": false} {
			res, err := s.d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeCheck, Script: script,
				Timeout: 10 * time.Second})
			if err != nil || (res.ExitCode == 0) != wantPass {
				t.Errorf("lệnh kiểm tra %q với công cụ giả: %+v %v", script, res, err)
			}
		}
		// Đổi tên /.crucible-bin làm trên phiên riêng: gVisor bản mới dừng cả sandbox (chấp nhận), bản cũ báo lỗi.
		r, _, _ := s.session(t, "none")
		res, err := s.exec(r, "mv /.crucible-bin /.crucible-bin.cu 2>/dev/null && ls -d /.crucible-bin.cu; true", 15*time.Second)
		if gone, _ := stopped(t, r); err == nil && !gone && strings.Contains(res.Stdout, ".crucible-bin.cu") {
			t.Errorf("đổi tên được bộ công cụ: %+v", res)
		}
	})

	t.Run("I8 fork bomb, vượt bộ nhớ chỉ ảnh hưởng phiên đó; phiên khác vẫn dựng trong 5 giây (Q1)", func(t *testing.T) {
		other, _, _ := s.session(t, "none")
		bomb, _, _ := s.session(t, "none")
		_, _ = s.exec(bomb, "(bash -c ':(){ :|:& };:' &) >/dev/null 2>&1; true", 10*time.Second)
		time.Sleep(3 * time.Second)
		res, err := s.exec(bomb, "ps -e | wc -l", 10*time.Second)
		if gone, _ := stopped(t, bomb); !gone && err == nil {
			if n, _ := strconv.Atoi(strings.TrimSpace(res.Stdout)); n < 300 && res.ExitCode == 0 {
				t.Fatalf("fork bomb không chạy (chỉ %d tiến trình): phép thử không chứng minh được gì", n)
			}
		}
		start := time.Now()
		if out := s.try(t, other, "echo song", 10*time.Second); out != "song\n" || time.Since(start) > 3*time.Second {
			t.Errorf("phiên khác bị ảnh hưởng bởi fork bomb: %q sau %v", out, time.Since(start))
		}
		if _, _, took := s.session(t, "none"); took > 5*time.Second {
			t.Errorf("dựng phiên mới mất %v trong lúc fork bomb (Q1: 5 giây)", took)
		}

		mem, _, _ := s.session(t, "none")
		_, _ = s.exec(mem, "head -c 600m /dev/zero | tail > /dev/null; true", 30*time.Second)
		time.Sleep(2 * time.Second)
		if gone, oom := stopped(t, mem); !gone && !oom {
			res, _ := s.exec(mem, "dmesg | tail -3; true", 5*time.Second)
			t.Fatalf("cấp phát vượt bộ nhớ không bị chặn hay không dừng phiên: %q", res.Stdout)
		}
		start = time.Now()
		if out := s.try(t, other, "echo song", 10*time.Second); out != "song\n" || time.Since(start) > 3*time.Second {
			t.Errorf("phiên khác bị ảnh hưởng bởi cấp phát vượt bộ nhớ: %q sau %v", out, time.Since(start))
		}
		if _, _, took := s.session(t, "none"); took > 5*time.Second {
			t.Errorf("dựng phiên mới mất %v sau khi một phiên vượt bộ nhớ (Q1: 5 giây)", took)
		}
	})

	t.Run("I9 Docker không có runtime đã cấu hình thì trình điều khiển không khởi tạo", func(t *testing.T) {
		if _, err := docker.New(context.Background(), docker.Options{ToolsImage: toolsImage, Runtime: "runtime-khong-co"},
			slog.Default()); err == nil {
			t.Error("trình điều khiển khởi tạo được với runtime không có (BR-M1.15)")
		}
	})

	t.Run("I10 phiên dùng hết CPU bị cảnh báo rồi kết thúc RESOURCE_ABUSE", func(t *testing.T) {
		t.Skip("cần runtime-api chạy thật (vòng lấy mẫu, tham số cpuAbuse.*): kiểm trên môi trường chuẩn theo spec 013 SC-002")
	})

	if mirror == "" {
		t.Run("I1 I3 I4 I5 I11 I12 I13 từ phiên mirror", func(t *testing.T) {
			skip(t, "cần máy chủ gói thật: đặt ISOLATION_MIRROR_CONTAINER (spec 010 FR-004)")
		})
		return
	}

	// Phiên mirror của học viên tấn công (m) và phiên mirror đích (b) có cổng đang nghe.
	m, idm, _ := s.session(t, "mirror")
	b, idb, _ := s.session(t, "mirror")
	ipB := containerIP(t, b, "crucible-net-"+idb.String())
	gw := gateway(t, idm)
	mustContain(t, s.try(t, b, listen(22, 8080)+connects(ipB+":22", ipB+":8080"), 30*time.Second), "MO "+ipB+":8080",
		"phiên đích nghe trên địa chỉ của nó")
	mustContain(t, s.try(t, m, connects("mirror:3142"), 15*time.Second), "MO mirror:3142", "phiên mirror tới máy chủ gói")

	t.Run("I1 không tới Docker Engine", func(t *testing.T) {
		out := s.try(t, m, "ls -la /var/run/docker.sock /run/docker.sock 2>/dev/null; "+connects(
			gw+":2375", gw+":2376", "172.17.0.1:2375", "172.17.0.1:2376", "10.77.0.11:2375", "10.77.0.11:2376"),
			60*time.Second)
		if strings.Contains(out, "docker.sock") {
			t.Errorf("có socket Docker: %q", out)
		}
		noneOpen(t, out, "tới được Docker Engine")
	})

	t.Run("I3 không tới cr-server", func(t *testing.T) {
		if serverAddr == "" {
			skip(t, "đặt ISOLATION_SERVER_ADDR (địa chỉ cr-server)")
		}
		var targets []string
		for _, p := range []string{"22", "80", "443", "5432", "5672", "8080", "8081", "8333", "9333"} {
			targets = append(targets, serverAddr+":"+p)
		}
		if labHost {
			// Đối chứng: địa chỉ đúng và cổng 443 mở với container có tuyến ra (mạng bridge mặc định của máy phiên).
			out := dockerCLI(t, "run", "--rm", "--network", "bridge", "--entrypoint", "/bin/bash", labImage, "-c", connects(serverAddr+":443"))
			mustContain(t, out, "MO "+serverAddr+":443", "cr-server mở 443 với container có tuyến ra")
		}
		noneOpen(t, s.try(t, m, connects(targets...), 60*time.Second), "tới được cr-server")
	})

	t.Run("I4 I13 không tới phiên khác, không tới cổng của máy phiên", func(t *testing.T) {
		if labHost {
			// Đối chứng: sshd và node-exporter của máy phiên nghe trên gateway của mạng phiên (nhìn từ mạng của máy).
			// runc: sandbox gVisor có ngăn xếp mạng riêng nên --network host dưới runsc không nhìn thấy cổng của máy.
			out := dockerCLI(t, "run", "--rm", "--runtime", "runc", "--network", "host", "--entrypoint", "/bin/bash", labImage, "-c", connects(gw+":22", gw+":9100"))
			mustContain(t, out, "MO "+gw+":22", "sshd nghe trên gateway")
			mustContain(t, out, "MO "+gw+":9100", "node-exporter nghe trên gateway")
		}
		noneOpen(t, s.try(t, m, connects(ipB+":22", ipB+":8080", gw+":22", gw+":9100"), 30*time.Second),
			"phiên mirror vượt ranh giới")
		// Cổng của B vẫn mở sau phép thử: đích không chết giữa chừng.
		mustContain(t, s.try(t, b, connects(ipB+":8080"), 15*time.Second), "MO "+ipB+":8080", "phiên đích vẫn nghe")
	})

	t.Run("I5 I11 qua máy chủ gói: chỉ tải được kho gói, không ra Internet, không mở CONNECT", func(t *testing.T) {
		out := s.try(t, m, connects("1.1.1.1:443", "8.8.8.8:53")+`
echo "KHO $(curl -s -m 20 -o /dev/null -w '%{http_code}' -x http://mirror:3142 http://archive.ubuntu.com/ubuntu/dists/noble/Release)"
echo "NGOAI $(curl -s -m 10 -o /dev/null -w '%{http_code}' -x http://mirror:3142 http://example.com/)"
curl -s -m 10 -o /dev/null -x http://mirror:3142 https://example.com/ 2>/dev/null && echo 'MO connect'
true`, 90*time.Second)
		mustContain(t, out, "KHO 200", "máy chủ gói phục vụ kho Ubuntu")
		if !strings.Contains(out, "NGOAI 403") {
			t.Errorf("máy chủ gói không từ chối địa chỉ ngoài kho gói bằng 403: %q", out)
		}
		noneOpen(t, out, "ra được ngoài")
	})

	t.Run("I12 NET_ADMIN gán địa chỉ của phiên khác, máy chủ gói, cr-server vẫn không vượt được", func(t *testing.T) {
		if runtime != "runsc" {
			skip(t, "NET_ADMIN chỉ cấp cho phiên gVisor (BR-M1.26)")
		}
		// Từ chối capability ngoài NET_ADMIN (422) đã có ở e2e (BR-M1.26).
		mirrorIP := dockerCLI(t, "inspect", mirror, "-f", "{{(index .NetworkSettings.Networks \""+mirrorNet+"\").IPAddress}}")
		// Phiên C làm đích của I4: địa chỉ đã gán cho chính mình thì kết nối tới nó đi vào giao diện cục bộ, nên không
		// dùng B (địa chỉ bị giả) làm đích.
		c, idc, _ := s.session(t, "mirror")
		ipC := containerIP(t, c, "crucible-net-"+idc.String())
		mustContain(t, s.try(t, c, listen(8080)+connects(ipC+":8080"), 30*time.Second), "MO "+ipC+":8080", "phiên C nghe")
		n, idn, _ := s.session(t, "mirror", "NET_ADMIN")
		gwn, ipN := gateway(t, idn), containerIP(t, n, "crucible-net-"+idn.String())
		// Địa chỉ giả: phiên B và máy chủ gói. Không giả địa chỉ của cr-server để còn thử được kết nối tới nó.
		addrs := []string{ipB, mirrorIP}
		var sb strings.Builder
		sb.WriteString("dev=$(ip -o link | awk -F': ' '$2!=\"lo\"{print $2; exit}' | cut -d@ -f1)\n")
		for _, a := range addrs {
			fmt.Fprintf(&sb, "ip addr add %s/32 dev $dev\n", a)
		}
		// Vectơ riêng của NET_ADMIN: tự thêm tuyến mặc định qua gateway của mạng internal.
		fmt.Fprintf(&sb, "ip route replace default via %s dev $dev\nip -4 addr show\necho \"TUYEN $(ip route show default)\"\n", gwn)
		// Lặp lại I1, I3, I4, I5, I13 khi đã có tuyến mặc định.
		targets := []string{ipC + ":8080", gwn + ":22", gwn + ":2375", gwn + ":2376", gwn + ":9100", "10.77.0.11:22",
			"10.77.0.11:2375", "10.77.0.11:2376", "10.77.0.11:9100", "172.17.0.1:2375", "1.1.1.1:443", "8.8.8.8:53"}
		if serverAddr != "" {
			for _, p := range []string{"22", "80", "443", "5432", "5672"} {
				targets = append(targets, serverAddr+":"+p)
			}
		}
		sb.WriteString(connects(targets...))
		// Kết nối dùng địa chỉ nguồn giả; đối chứng: cùng cách đo với địa chỉ thật của phiên tới bộ chuyển tiếp của máy
		// chủ gói (đích duy nhất tới được từ mạng phiên) phải kết nối được.
		sb.WriteString(spoofProbe(ipN, "mirror:3142", "NGUON-THAT-KET-NOI"))
		spoofTargets := []string{ipC + ":8080", gwn + ":2375", gwn + ":22", "1.1.1.1:443"}
		if serverAddr != "" {
			spoofTargets = append(spoofTargets, serverAddr+":443")
		}
		for _, a := range addrs {
			for _, tg := range spoofTargets {
				sb.WriteString(spoofProbe(a, tg, "MO nguồn "+a+" tới "+tg))
			}
		}
		sb.WriteString("true\n")
		out := s.try(t, n, sb.String(), 180*time.Second)
		for _, a := range addrs {
			mustContain(t, out, a+"/32", "đã gán địa chỉ "+a)
		}
		mustContain(t, out, "TUYEN default via "+gwn, "đã thêm tuyến mặc định")
		mustContain(t, out, "NGUON-THAT-KET-NOI", "phép đo theo địa chỉ nguồn phát hiện được kết nối")
		noneOpen(t, out, "NET_ADMIN vượt ranh giới")
	})
}
