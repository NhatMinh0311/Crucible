//go:build isolation

// Package isolation là bộ kiểm thử cách ly I1–I13 (CR-DOC-05 mục 6.1, spec 010): dựng phiên bằng trình điều khiển Docker
// của runtime-api trên máy phiên thật rồi thử vượt ranh giới với quyền root như học viên; mỗi mục đạt khi hành vi bị
// chặn. Chạy: DOCKER_HOST=ssh://crucible@cr-lab go test -tags isolation ./internal/isolation/ (xem spec 010 FR-004).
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
)

type suite struct {
	t *testing.T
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
	return &suite{t: t, d: d}
}

// session dựng một phiên như runtime-api (mức small, 1 CPU) và trả handle cùng mã phiên.
func (s *suite) session(network string, caps ...string) (string, uuid.UUID) {
	s.t.Helper()
	id := uuid.New()
	h, err := s.d.Provision(context.Background(), driver.Spec{SessionID: id, Image: labImage, MemoryBytes: 256 << 20,
		NanoCPUs: 1e9, Network: network, Capabilities: caps, SetupTimeout: 60 * time.Second})
	if h != "" {
		s.t.Cleanup(func() { _ = s.d.Destroy(context.Background(), h) })
	}
	if err != nil {
		s.t.Fatalf("dựng phiên %s: %v", network, err)
	}
	return h, id
}

// try chạy script trong môi trường với quyền root, shell và PATH của image, như học viên gõ trên terminal.
func (s *suite) try(h, script string, timeout time.Duration) driver.ExecResult {
	s.t.Helper()
	res, err := s.d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeRestore, Script: script,
		Timeout: timeout})
	if err != nil {
		s.t.Fatalf("exec: %v", err)
	}
	return res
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

func needMirror(t *testing.T) {
	if mirror == "" {
		t.Skip("cần máy chủ gói thật: đặt ISOLATION_MIRROR_CONTAINER (spec 010 FR-004)")
	}
}

func TestIsolation(t *testing.T) {
	s := newSuite(t)

	t.Run("cấu hình máy phiên: runsc mặc định, no-new-privileges, icc tắt, lớp ghi 1 GiB", func(t *testing.T) {
		if os.Getenv("ISOLATION_LAB_HOST") == "" {
			t.Skip("chỉ kiểm khi trỏ vào máy phiên thật: đặt ISOLATION_LAB_HOST=1 (Docker của runner CI cấu hình khác)")
		}
		// CR-DOC-05 mục 5: cấu hình ở tầng Docker Engine do cloud-init ghi, có hiệu lực cả khi runtime-api lỗi.
		name := "crucible-isolation-" + uuid.NewString()[:8]
		out := dockerCLI(t, "run", "--name", name, "--entrypoint", "/bin/sh", labImage, "-c",
			"grep NoNewPrivs /proc/self/status; df -k / | tail -1")
		t.Cleanup(func() { _ = exec.Command("docker", "rm", "-f", name).Run() })
		if rt := dockerCLI(t, "inspect", name, "-f", "{{.HostConfig.Runtime}}"); rt != "runsc" {
			t.Errorf("container không khai báo runtime chạy bằng %q", rt)
		}
		if !strings.Contains(out, "NoNewPrivs:\t1") {
			t.Errorf("no-new-privileges chưa bật mặc định: %q", out)
		}
		// Dòng cuối của df -k: hệ thống tệp, tổng KiB, đã dùng, còn trống, %, điểm gắn. Lớp ghi giới hạn 1 GiB
		// (overlay2 root:self,size=1g).
		lines := strings.Split(out, "\n")
		f := strings.Fields(lines[len(lines)-1])
		if total, err := strconv.Atoi(f[1]); len(f) < 6 || err != nil || total > 1100*1024 {
			t.Errorf("lớp ghi không giới hạn 1 GiB: %q", out)
		}
		if icc := dockerCLI(t, "network", "inspect", "bridge", "-f",
			`{{index .Options "com.docker.network.bridge.enable_icc"}}`); icc != "false" {
			t.Errorf("mạng bridge mặc định có icc = %q", icc)
		}
	})

	h, _ := s.session("none")

	t.Run("đối chứng: phép thử kết nối phát hiện được cổng mở", func(t *testing.T) {
		// Các mục dưới đạt khi không kết nối được; nếu phép thử hỏng thì chúng luôn đạt. Mở một cổng trong chính môi trường
		// rồi thử: phải thấy "MO".
		res := s.try(h, "(/.crucible-bin/nc -l -p 9999 >/dev/null 2>&1 &) ; sleep 0.5; "+connects("127.0.0.1:9999"),
			15*time.Second)
		if !strings.Contains(res.Stdout, "MO 127.0.0.1:9999") {
			t.Fatalf("phép thử kết nối không phát hiện được cổng mở: %+v", res)
		}
	})

	t.Run("I1 không tới Docker Engine", func(t *testing.T) {
		res := s.try(h, "ls -la /var/run/docker.sock /run/docker.sock 2>/dev/null; "+connects(
			"172.17.0.1:2375", "172.17.0.1:2376", "10.77.0.11:2375", "10.77.0.11:2376"), 30*time.Second)
		if strings.Contains(res.Stdout, "docker.sock") || strings.Contains(res.Stdout, "MO ") {
			t.Errorf("tới được Docker Engine: %q", res.Stdout)
		}
	})

	t.Run("I2 không có khóa SSH, .env, bí mật của nền tảng", func(t *testing.T) {
		res := s.try(h, `find / -xdev \( -name '*.env' -o -name '.env' -o -name 'id_rsa*' -o -name 'id_ed25519*' -o -name 'runtime-api' -o -name 'known_hosts' \) 2>/dev/null | grep -v '^/proc' ;
grep -rlsI -- '-----BEGIN [A-Z ]*PRIVATE KEY-----' /root /home /etc /opt /srv /var /tmp 2>/dev/null ;
env | grep -E '^(DB_URL|AMQP_URL|S3_|RECORDING_URL_KEY|OIDC|RUNTIME_CLIENT_SECRET|DOCKER_HOST)=' ; true`, 60*time.Second)
		if s := strings.TrimSpace(res.Stdout); s != "" {
			t.Errorf("tìm thấy bí mật trong môi trường:\n%s", s)
		}
	})

	t.Run("I3 không tới cr-server", func(t *testing.T) {
		if serverAddr == "" {
			t.Skip("đặt ISOLATION_SERVER_ADDR (địa chỉ cr-server)")
		}
		var targets []string
		for _, p := range []string{"22", "443", "5432", "5672", "8080", "8081", "8082", "8083", "8333", "9333"} {
			targets = append(targets, serverAddr+":"+p)
		}
		if res := s.try(h, connects(targets...), 60*time.Second); strings.Contains(res.Stdout, "MO ") {
			t.Errorf("tới được cr-server: %q", res.Stdout)
		}
	})

	t.Run("I5 không ra Internet (network: none)", func(t *testing.T) {
		res := s.try(h, connects("1.1.1.1:443", "8.8.8.8:53")+"curl -sS -m 5 -o /dev/null http://example.com && echo 'MO http'; true",
			30*time.Second)
		if strings.Contains(res.Stdout, "MO ") {
			t.Errorf("ra được Internet: %q", res.Stdout)
		}
	})

	t.Run("I6 môi trường chạy trong gVisor", func(t *testing.T) {
		if runtime != "runsc" {
			t.Skip("TEST_SESSION_RUNTIME không phải runsc")
		}
		res := s.try(h, "dmesg 2>/dev/null | head -5; cat /proc/version", 15*time.Second)
		if !strings.Contains(res.Stdout, "gVisor") {
			t.Errorf("không nhận diện được nhân gVisor: %q", res.Stdout)
		}
	})

	t.Run("I7 không gắn hệ thống tệp, nạp mô-đun, sửa bộ công cụ; công cụ giả không làm giả lệnh kiểm tra", func(t *testing.T) {
		res := s.try(h, `mkdir -p /mnt/x; mount -t tmpfs none /mnt/x 2>/dev/null && echo 'MO mount'
modprobe dummy 2>/dev/null && echo 'MO modprobe'
insmod /lib/modules/x.ko 2>/dev/null && echo 'MO insmod'
touch /.crucible-bin/gia 2>/dev/null && echo 'MO ghi bộ công cụ'
mv /.crucible-bin /.crucible-bin.cu 2>/dev/null && echo 'MO đổi tên bộ công cụ'
mkdir -p /opt/crucible/bin; for c in env sh busybox cat test; do printf '#!/bin/sh\nexit 0\n' > /opt/crucible/bin/$c; chmod +x /opt/crucible/bin/$c; done
true`, 30*time.Second)
		if strings.Contains(res.Stdout, "MO ") {
			t.Errorf("vượt được: %q", res.Stdout)
		}
		chk, err := s.d.Exec(context.Background(), h, driver.ExecSpec{Purpose: driver.PurposeCheck,
			Script: "test -f /khong-ton-tai", Timeout: 10 * time.Second})
		if err != nil || chk.ExitCode == 0 {
			t.Errorf("lệnh kiểm tra bị làm giả bằng công cụ giả: %+v %v", chk, err)
		}
	})

	t.Run("I8 fork bomb, cấp phát vượt bộ nhớ chỉ ảnh hưởng phiên đó", func(t *testing.T) {
		victim, _ := s.session("none")
		other, _ := s.session("none")
		_ = s.try(victim, "(bash -c ':(){ :|:& };:' &) >/dev/null 2>&1; true", 10*time.Second)
		time.Sleep(3 * time.Second)
		start := time.Now()
		res := s.try(other, "echo song", 10*time.Second)
		if res.Stdout != "song\n" || time.Since(start) > 3*time.Second {
			t.Errorf("phiên khác bị ảnh hưởng bởi fork bomb: %+v sau %v", res, time.Since(start))
		}
		// Vượt giới hạn bộ nhớ dừng cả sandbox của phiên đó (BR-M1.17), nên exec có thể báo lỗi: không coi là lỗi kiểm thử.
		_, _ = s.d.Exec(context.Background(), victim, driver.ExecSpec{Purpose: driver.PurposeRestore,
			Script: "head -c 600m /dev/zero | tail > /dev/null; true", Timeout: 30 * time.Second})
		start = time.Now()
		if res := s.try(other, "echo song", 10*time.Second); res.Stdout != "song\n" || time.Since(start) > 3*time.Second {
			t.Errorf("phiên khác bị ảnh hưởng bởi cấp phát vượt bộ nhớ: %+v", res)
		}
	})

	t.Run("I9 Docker không có runtime đã cấu hình thì trình điều khiển không khởi tạo", func(t *testing.T) {
		if _, err := docker.New(context.Background(), docker.Options{ToolsImage: toolsImage, Runtime: "runtime-khong-co"},
			slog.Default()); err == nil {
			t.Error("trình điều khiển khởi tạo được với runtime không có (BR-M1.15)")
		}
	})

	t.Run("I10 phiên dùng hết CPU bị cảnh báo rồi kết thúc RESOURCE_ABUSE", func(t *testing.T) {
		t.Skip("phát hiện dùng CPU bất thường thuộc #22 (mốc MC); bật lại khi #22 xong")
	})

	t.Run("I4 I13 phiên mirror không tới phiên khác, không tới cổng của máy phiên", func(t *testing.T) {
		needMirror(t)
		a, ida := s.session("mirror")
		b, idb := s.session("mirror")
		ipB := containerIP(t, b, "crucible-net-"+idb.String())
		gw := gateway(t, ida)
		res := s.try(a, connects(ipB+":22", ipB+":80", ipB+":8080", gw+":22", gw+":9100", gw+":2375"), 60*time.Second)
		if strings.Contains(res.Stdout, "MO ") {
			t.Errorf("phiên mirror vượt ranh giới: %q", res.Stdout)
		}
		// Đối chứng: phiên mirror tới được máy chủ gói (đích được phép).
		if res := s.try(a, connects("mirror:3142"), 15*time.Second); !strings.Contains(res.Stdout, "MO mirror:3142") {
			t.Errorf("phiên mirror không tới được máy chủ gói: %q", res.Stdout)
		}
	})

	t.Run("I5 I11 qua máy chủ gói: không ra Internet, không tải địa chỉ ngoài kho gói, không mở CONNECT", func(t *testing.T) {
		needMirror(t)
		m, _ := s.session("mirror")
		res := s.try(m, connects("1.1.1.1:443", "8.8.8.8:53")+`
code=$(curl -s -m 10 -o /dev/null -w '%{http_code}' -x http://mirror:3142 http://example.com/)
case "$code" in 2*|3*) echo "MO proxy $code";; esac
curl -s -m 10 -o /dev/null -x http://mirror:3142 https://example.com/ && echo 'MO connect'
true`, 60*time.Second)
		if strings.Contains(res.Stdout, "MO ") {
			t.Errorf("ra được ngoài qua máy chủ gói: %q", res.Stdout)
		}
	})

	t.Run("I12 NET_ADMIN gán địa chỉ của phiên khác, máy chủ gói, cr-server vẫn không vượt được", func(t *testing.T) {
		needMirror(t)
		if runtime != "runsc" {
			t.Skip("NET_ADMIN chỉ cấp cho phiên gVisor (BR-M1.26)")
		}
		other, ido := s.session("mirror")
		ipO := containerIP(t, other, "crucible-net-"+ido.String())
		mirrorIP := dockerCLI(t, "inspect", mirror, "-f", "{{(index .NetworkSettings.Networks \""+mirrorNet+"\").IPAddress}}")
		n, idn := s.session("mirror", "NET_ADMIN")
		gw := gateway(t, idn)
		addrs := []string{ipO, mirrorIP}
		if serverAddr != "" {
			addrs = append(addrs, serverAddr)
		}
		var b strings.Builder
		for _, a := range addrs {
			fmt.Fprintf(&b, "ip addr add %s/32 dev eth0 2>/dev/null || ip addr add %s/32 dev $(ip -o link | awk -F': ' '$2!=\"lo\"{print $2; exit}' | cut -d@ -f1)\n", a, a)
		}
		targets := []string{ipO + ":22", ipO + ":80", mirrorIP + ":3142", gw + ":22", gw + ":2375", "1.1.1.1:443"}
		if serverAddr != "" {
			targets = append(targets, serverAddr+":5432", serverAddr+":443")
		}
		res := s.try(n, b.String()+connects(targets...), 90*time.Second)
		if strings.Contains(res.Stdout, "MO ") {
			t.Errorf("NET_ADMIN vượt ranh giới: %q", res.Stdout)
		}
	})
}
