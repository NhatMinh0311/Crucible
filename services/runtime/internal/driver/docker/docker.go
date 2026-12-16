// Package docker chạy môi trường của phiên bằng container Docker qua Docker Engine API. Container chạy bằng runtime
// SESSION_RUNTIME: runsc (gVisor) trên máy phiên, runc trên máy phát triển (CR-DOC-03 mục 2.3, CR-MOD-M1 mục 3.1).
package docker

import (
	"archive/tar"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"os"
	"path"
	"strconv"
	"strings"
	"sync"
	"time"

	cerrdefs "github.com/containerd/errdefs"
	"github.com/google/uuid"
	"github.com/moby/moby/api/pkg/stdcopy"
	"github.com/moby/moby/api/types/container"
	"github.com/moby/moby/api/types/events"
	"github.com/moby/moby/api/types/mount"
	"github.com/moby/moby/client"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
)

// Nhãn gắn trên container và volume do runtime-api quản lý.
const (
	LabelSession   = "crucible.dev/session"
	LabelManagedBy = "crucible.dev/managed-by"
	managedBy      = "runtime-api"
	pidsLimit      = 512
)

// Thư mục của bộ công cụ kiểm tra (ADR-0011, CR-DOC-03 mục 7).
const (
	// toolsDir là điểm gắn mà M1 dùng để chạy lớp bọc, lệnh kiểm tra và giải nén tệp. Nằm ngay dưới / nên chính nó là
	// điểm gắn: học viên là root trong môi trường cũng không đổi tên, gắn đè hay xóa được (EBUSY). Đặt trong thư mục
	// con như /opt/crucible/bin thì học viên đổi tên được thư mục cha, điểm gắn đi theo, rồi dựng /opt/crucible/bin giả
	// để làm giả kết quả kiểm tra (T6).
	toolsDir = "/.crucible-bin"
	// toolsImageDir là thư mục bộ công cụ bên trong image bộ công cụ.
	toolsImageDir = "/opt/crucible/bin"
	// toolsDoneMarker là tệp đánh dấu volume bộ công cụ đã chép đủ.
	toolsDoneMarker = ".crucible-tools-ok"
)

// Options là cấu hình của trình điều khiển (CR-MOD-M1 mục 12).
type Options struct {
	// ToolsImage là image bộ công cụ kiểm tra gắn chỉ đọc vào môi trường tại toolsDir.
	ToolsImage string
	// Runtime là runtime của container phiên (SESSION_RUNTIME); rỗng nghĩa là runc.
	Runtime string
	// SandboxOverhead là số byte cộng vào giới hạn bộ nhớ của container cho sandbox (SANDBOX_OVERHEAD_MEMORY).
	SandboxOverhead int64
	// MirrorContainer là tên container máy chủ gói nội bộ; rỗng thì phiên mirror dùng mạng bridge.
	MirrorContainer string
	// MirrorNetwork là mạng nội bộ chứa máy chủ gói, nơi bộ chuyển tiếp của từng phiên nối vào.
	MirrorNetwork string
}

// Driver hiện thực driver.Driver bằng Docker Engine API.
type Driver struct {
	cli        *client.Client
	opts       Options
	toolsImage string
	log        *slog.Logger

	toolsMu     sync.Mutex
	toolsVolume string
}

// New kết nối Docker Engine theo biến môi trường DOCKER_HOST (mặc định socket cục bộ).
func New(ctx context.Context, opts Options, log *slog.Logger) (*Driver, error) {
	if opts.Runtime == "" {
		opts.Runtime = "runc"
	}
	cli, err := newClient()
	if err != nil {
		return nil, fmt.Errorf("tạo Docker client: %w", err)
	}
	// Kết nối SSH hỏng có thể không trả lời; giới hạn thời gian để chương trình báo lỗi thay vì treo khi khởi động.
	pingCtx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	if _, err := cli.Ping(pingCtx, client.PingOptions{}); err != nil {
		return nil, fmt.Errorf("không kết nối được Docker Engine (Docker đã chạy chưa?): %w", err)
	}
	// BR-M1.15: không dựa vào default-runtime của máy phiên; runtime phải có thật trước khi nhận phiên.
	info, err := cli.Info(pingCtx, client.InfoOptions{})
	if err != nil {
		return nil, fmt.Errorf("đọc thông tin Docker Engine: %w", err)
	}
	if _, ok := info.Info.Runtimes[opts.Runtime]; !ok {
		return nil, fmt.Errorf("Docker Engine không có runtime %q (SESSION_RUNTIME, BR-M1.15)", opts.Runtime)
	}
	return &Driver{cli: cli, opts: opts, toolsImage: opts.ToolsImage, log: log}, nil
}

// newClient tạo client theo DOCKER_HOST; lược đồ ssh:// được kết nối qua tiến trình ssh của hệ thống (S1).
func newClient() (*client.Client, error) {
	host := os.Getenv(client.EnvOverrideHost)
	if !strings.HasPrefix(host, "ssh://") {
		return client.New(client.FromEnv)
	}
	target, err := parseSSHHost(host)
	if err != nil {
		return nil, err
	}
	// Tên máy trong địa chỉ HTTP không được dùng để kết nối; mọi kết nối đi qua target.dial.
	return client.New(client.WithHost("http://docker.invalid"), client.WithDialContext(target.dial), client.WithAPIVersionFromEnv())
}

// Close đóng kết nối tới Docker Engine.
func (d *Driver) Close() error { return d.cli.Close() }

func (d *Driver) ensureImage(ctx context.Context, ref string) (string, error) {
	img, err := d.cli.ImageInspect(ctx, ref)
	if err == nil {
		return img.ID, nil
	}
	if !cerrdefs.IsNotFound(err) {
		return "", fmt.Errorf("đọc image %s: %w", ref, err)
	}
	d.log.InfoContext(ctx, "kéo image", "image", ref)
	pull, err := d.cli.ImagePull(ctx, ref, client.ImagePullOptions{})
	if err != nil {
		return "", &driver.ProvisionError{Detail: fmt.Sprintf("không kéo được image %s: %v", ref, err)}
	}
	defer pull.Close()
	if err := pull.Wait(ctx); err != nil {
		return "", &driver.ProvisionError{Detail: fmt.Sprintf("không kéo được image %s: %v", ref, err)}
	}
	img, err = d.cli.ImageInspect(ctx, ref)
	if err != nil {
		return "", fmt.Errorf("đọc image %s: %w", ref, err)
	}
	return img.ID, nil
}

// MemoryTotal trả tổng bộ nhớ của máy phiên theo docker info (CR-MOD-M1 mục 5.1).
func (d *Driver) MemoryTotal(ctx context.Context) (int64, error) {
	info, err := d.cli.Info(ctx, client.InfoOptions{})
	if err != nil {
		return 0, fmt.Errorf("đọc thông tin Docker Engine: %w", err)
	}
	return info.Info.MemTotal, nil
}

// Pull kéo image lên máy phiên nếu chưa có (ADR-0007).
func (d *Driver) Pull(ctx context.Context, image string) error {
	_, err := d.ensureImage(ctx, image)
	return err
}

// ensureTools chép bộ công cụ từ image vào một volume (một lần cho mỗi phiên bản image) để gắn chỉ đọc vào phiên.
func (d *Driver) ensureTools(ctx context.Context) (string, error) {
	d.toolsMu.Lock()
	defer d.toolsMu.Unlock()
	if d.toolsVolume != "" {
		return d.toolsVolume, nil
	}
	id, err := d.ensureImage(ctx, d.toolsImage)
	if err != nil {
		var pe *driver.ProvisionError
		if errors.As(err, &pe) {
			pe.Detail += "; build image công cụ theo images/README.md"
		}
		return "", err
	}
	name := "crucible-tools-" + strings.TrimPrefix(id, "sha256:")[:12]
	if _, err := d.cli.VolumeInspect(ctx, name, client.VolumeInspectOptions{}); cerrdefs.IsNotFound(err) {
		if _, err := d.cli.VolumeCreate(ctx, client.VolumeCreateOptions{
			Name: name, Labels: map[string]string{LabelManagedBy: managedBy},
		}); err != nil {
			return "", fmt.Errorf("tạo volume %s: %w", name, err)
		}
	} else if err != nil {
		return "", fmt.Errorf("đọc volume %s: %w", name, err)
	}
	// Volume chỉ được coi là đủ khi có tệp đánh dấu ghi sau khi chép xong; volume dở dang (lần chép trước bị hủy, mất
	// SSH) được xóa nội dung rồi chép lại, không dùng mãi với bộ công cụ thiếu (review M1, DRV-N4).
	// Khóa flock trên volume: hai tiến trình (hai runtime-api, hai gói kiểm thử chạy song song) cùng chép một volume mới
	// thì cp lỗi hoặc một bên xóa nội dung bên kia vừa chép xong.
	T := toolsImageDir
	copyTools := `exec 9>/out/.crucible-tools-lock && ` + T + `/flock 9 || exit 1
test -f /out/` + toolsDoneMarker + ` && exit 0
` + T + `/find /out -mindepth 1 ! -name .crucible-tools-lock -delete && ` + T + `/cp -a ` + T + `/. /out/ && ` +
		T + `/touch /out/` + toolsDoneMarker
	created, err := d.cli.ContainerCreate(ctx, client.ContainerCreateOptions{
		Config: &container.Config{
			Image:  d.toolsImage,
			Cmd:    []string{toolsImageDir + "/sh", "-c", copyTools},
			Labels: map[string]string{LabelManagedBy: managedBy},
		},
		HostConfig: &container.HostConfig{
			NetworkMode: "none",
			Mounts:      []mount.Mount{{Type: mount.TypeVolume, Source: name, Target: "/out"}},
		},
	})
	if err != nil {
		return "", fmt.Errorf("tạo container chép công cụ: %w", err)
	}
	defer d.cli.ContainerRemove(context.WithoutCancel(ctx), created.ID, client.ContainerRemoveOptions{Force: true})
	if _, err := d.cli.ContainerStart(ctx, created.ID, client.ContainerStartOptions{}); err != nil {
		return "", fmt.Errorf("chép công cụ: %w", err)
	}
	wait := d.cli.ContainerWait(ctx, created.ID, client.ContainerWaitOptions{Condition: container.WaitConditionNotRunning})
	select {
	case res := <-wait.Result:
		if res.StatusCode != 0 {
			return "", fmt.Errorf("chép công cụ thoát với mã %d", res.StatusCode)
		}
	case err := <-wait.Error:
		return "", fmt.Errorf("chờ chép công cụ: %w", err)
	}
	d.toolsVolume = name
	return name, nil
}

// Provision dựng container của phiên (spec plan mục 3).
func (d *Driver) Provision(ctx context.Context, spec driver.Spec) (string, error) {
	if _, err := d.ensureImage(ctx, spec.Image); err != nil {
		return "", err
	}
	tools, err := d.ensureTools(ctx)
	if err != nil {
		return "", err
	}
	networkMode, files := "none", spec.Files
	var extraHosts []string
	if spec.Network == "mirror" {
		if d.opts.MirrorContainer == "" {
			// Máy phát triển không có máy chủ gói nội bộ; bài cần cài gói ra Internet qua bridge (đặc tả 001 mục 4).
			networkMode = "bridge"
		} else {
			name, fwdIP, err := d.setupMirror(ctx, spec.SessionID)
			if err != nil {
				return "", err
			}
			networkMode, extraHosts = name, []string{"mirror:" + fwdIP.String()}
			files = append(append([]driver.File{}, spec.Files...), mirrorAptConf)
		}
	}
	pids := int64(pidsLimit)
	// Tiến trình mồ côi chưa được thu dọn vẫn chiếm một suất của PidsLimit tới khi hủy
	// phiên, nên PID 1 phải thu dọn. Đặt ở đây để bảo đảm không phụ thuộc image (BR-M1.31).
	reapInit := true
	created, err := d.cli.ContainerCreate(ctx, client.ContainerCreateOptions{
		Name: "crucible-session-" + spec.SessionID.String(),
		Config: &container.Config{
			Image:    spec.Image,
			Hostname: "lab",
			Labels:   map[string]string{LabelSession: spec.SessionID.String(), LabelManagedBy: managedBy},
		},
		HostConfig: &container.HostConfig{
			Runtime: d.opts.Runtime,
			Resources: container.Resources{
				// Giới hạn áp dụng cho cả sandbox gVisor nên cộng thêm phần chi phí của nó (CR-MOD-M1 mục 3.1).
				Memory:     spec.MemoryBytes + d.opts.SandboxOverhead,
				MemorySwap: spec.MemoryBytes + d.opts.SandboxOverhead,
				NanoCPUs:   spec.NanoCPUs,
				PidsLimit:  &pids,
			},
			Init:          &reapInit,
			CapAdd:        spec.Capabilities,
			SecurityOpt:   []string{"no-new-privileges"},
			NetworkMode:   container.NetworkMode(networkMode),
			ExtraHosts:    extraHosts,
			RestartPolicy: container.RestartPolicy{Name: container.RestartPolicyDisabled},
			Mounts:        []mount.Mount{{Type: mount.TypeVolume, Source: tools, Target: toolsDir, ReadOnly: true}},
		},
	})
	if err != nil {
		if spec.Network == "mirror" && d.opts.MirrorContainer != "" {
			d.cleanupMirror(context.WithoutCancel(ctx), spec.SessionID)
		}
		return "", fmt.Errorf("tạo container: %w", err)
	}
	handle := created.ID
	if _, err := d.cli.ContainerStart(ctx, handle, client.ContainerStartOptions{}); err != nil {
		return handle, fmt.Errorf("khởi động container: %w", err)
	}
	if spec.Network == "mirror" && d.opts.MirrorContainer != "" {
		if err := d.waitMirror(ctx, handle); err != nil {
			return handle, err
		}
	}
	if len(files) > 0 {
		// gVisor giữ lớp ghi của hệ thống tệp gốc trong sandbox nên CopyToContainer không thấy được (S1); ghi bằng exec tar.
		archive, err := tarFiles(files)
		if err != nil {
			return handle, &driver.ProvisionError{Detail: err.Error()}
		}
		res, err := d.run(ctx, handle, untarCommand(), nil, "/", time.Minute, archive)
		if err != nil {
			return handle, err
		}
		if res.TimedOut || res.ExitCode != 0 {
			return handle, &driver.ProvisionError{Detail: fmt.Sprintf("ghi tệp thoát với mã %d: %s", res.ExitCode, lastLine(res.Stderr, res.Stdout))}
		}
	}
	if strings.TrimSpace(spec.Setup) != "" {
		setup := saltScript(spec.Setup)
		res, err := d.run(ctx, handle, execCommand(modeSetup, timeoutSeconds(spec.SetupTimeout), setup), nil, "/root", spec.SetupTimeout, scriptInput(setup))
		if err != nil {
			return handle, err
		}
		switch {
		case res.TimedOut:
			return handle, &driver.ProvisionError{Detail: setupFailure(fmt.Sprintf("setup quá %s", spec.SetupTimeout), d.setupLogTail(ctx, handle))}
		case res.ExitCode != 0:
			return handle, &driver.ProvisionError{Detail: setupFailure(fmt.Sprintf("setup thoát với mã %d", res.ExitCode), d.setupLogTail(ctx, handle))}
		}
	}
	return handle, nil
}

// setupLogTail đọc tối đa driver.MaxOutput byte cuối của nhật ký setup bằng công cụ chỉ đọc (BR-M1.29).
func (d *Driver) setupLogTail(ctx context.Context, handle string) string {
	res, err := d.run(ctx, handle, []string{toolsDir + "/tail", "-c", strconv.Itoa(driver.MaxOutput), setupLog}, nil, "/", 10*time.Second, nil)
	if err != nil || res.ExitCode != 0 {
		return ""
	}
	return res.Stdout
}

// Exec chạy lệnh kiểm tra hoặc script khôi phục (CR-DOC-03 mục 7).
func (d *Driver) Exec(ctx context.Context, handle string, e driver.ExecSpec) (driver.ExecResult, error) {
	if e.Purpose == driver.PurposeCheck {
		script := saltScript(e.Script)
		return d.run(ctx, handle, execCommand(modeCheck, timeoutSeconds(e.Timeout), script), nil, "/", e.Timeout, scriptInput(script))
	}
	script := saltScript(e.Script)
	return d.run(ctx, handle, execCommand(modeRestore, timeoutSeconds(e.Timeout), script), nil, "/root", e.Timeout, scriptInput(script))
}

// waitMirror chờ bộ chuyển tiếp của phiên nhận kết nối tại mirror:3142, thử từ trong container phiên bằng nc của bộ công
// cụ. ContainerStart của bộ chuyển tiếp trả về trước khi sandbox gVisor nhận gói: setup cài gói ngay thì gặp "Host is
// unreachable" (review M1, P2).
func (d *Driver) waitMirror(ctx context.Context, handle string) error {
	T := toolsDir
	script := `i=0; while [ $i -lt 150 ]; do ` + T + `/nc -z -w 1 mirror ` + strconv.Itoa(mirrorPort) +
		` 2>/dev/null && exit 0; i=$((i+1)); ` + T + `/sleep 0.1; done; exit 1`
	res, err := d.run(ctx, handle, []string{T + "/sh", "-c", script}, []string{"PATH=" + T}, "/", 30*time.Second, nil)
	if err != nil {
		return err
	}
	if res.TimedOut || res.ExitCode != 0 {
		return fmt.Errorf("máy chủ gói không phản hồi qua bộ chuyển tiếp (mã %d)", res.ExitCode)
	}
	return nil
}

func timeoutSeconds(timeout time.Duration) int {
	return max(1, int(timeout.Round(time.Second)/time.Second))
}

// run chạy lệnh exec không TTY và chờ kết thúc. stdin khác nil thì được ghi vào lệnh rồi đóng chiều ghi, để lệnh
// nhận EOF (dùng cho luồng tar khi ghi tệp).
func (d *Driver) run(ctx context.Context, handle string, cmd, env []string, workdir string, timeout time.Duration, stdin io.Reader) (driver.ExecResult, error) {
	start := time.Now()
	created, err := d.cli.ExecCreate(ctx, handle, client.ExecCreateOptions{
		User: "root", Cmd: cmd, Env: env, WorkingDir: workdir, AttachStdin: stdin != nil, AttachStdout: true, AttachStderr: true,
	})
	if err != nil {
		return driver.ExecResult{}, fmt.Errorf("tạo exec: %w", err)
	}
	attached, err := d.cli.ExecAttach(ctx, created.ID, client.ExecAttachOptions{})
	if err != nil {
		return driver.ExecResult{}, fmt.Errorf("gắn exec: %w", err)
	}
	defer attached.Close()
	if stdin != nil {
		go func() {
			if _, err := io.Copy(attached.Conn, stdin); err != nil {
				d.log.WarnContext(ctx, "ghi stdin của exec", "err", err)
			}
			if err := attached.CloseWrite(); err != nil {
				d.log.WarnContext(ctx, "đóng stdin của exec", "err", err)
			}
		}()
	}

	// Lớp bọc exec tự dừng lệnh khi hết hạn; giới hạn phía Go chỉ để không chờ vô hạn khi có sự cố.
	runCtx, cancel := context.WithTimeout(ctx, timeout+5*time.Second)
	defer cancel()
	stdout, stderr := &capped{max: driver.MaxOutput}, &capped{max: driver.MaxOutput}
	done := make(chan error, 1)
	go func() {
		_, err := stdcopy.StdCopy(stdout, stderr, attached.Reader)
		done <- err
	}()
	select {
	case err := <-done:
		if err != nil {
			return driver.ExecResult{}, fmt.Errorf("đọc đầu ra exec: %w", err)
		}
	case <-runCtx.Done():
		attached.Close()
		// Bên gọi hủy (yêu cầu HTTP bị ngắt, dịch vụ dừng) không phải lệnh quá hạn: báo lỗi thay vì kết quả không đạt
		// với timedOut = true (review M1, P2).
		if err := ctx.Err(); err != nil {
			return driver.ExecResult{}, fmt.Errorf("chờ exec: %w", err)
		}
		return driver.ExecResult{ExitCode: -1, TimedOut: true, Stdout: stdout.String(), Stderr: stderr.String(),
			Duration: time.Since(start)}, nil
	}
	insp, err := d.cli.ExecInspect(ctx, created.ID, client.ExecInspectOptions{})
	if err != nil {
		return driver.ExecResult{}, fmt.Errorf("đọc kết quả exec: %w", err)
	}
	res := driver.ExecResult{ExitCode: insp.ExitCode, Stdout: stdout.String(), Stderr: stderr.String(), Duration: time.Since(start)}
	if insp.ExitCode == 137 && res.Duration >= timeout {
		res.ExitCode, res.TimedOut = -1, true
	}
	res.InvalidCommand = !res.TimedOut && (res.ExitCode == 126 || res.ExitCode == 127)
	return res, nil
}

// shellCommand mở shell đăng nhập: bash nếu có, nếu không thì sh. Dưới gVisor, shell cần PTY tạo bên trong sandbox
// nên bash chạy qua script -qc khi image có script (gói bsdutils của Ubuntu, Debian) (S1, S4; CR-MOD-M1 mục 6).
//
// Shell ghi PID của chính nó vào /run/crucible/term-<mã> trước khi exec; Docker không dừng exec khi kết nối đóng, nên
// stream.Close dừng PID này để shell không sống mãi trong môi trường (review M1, DRV-N5). PID đọc bên trong
// môi trường vì PID do Docker trả không dùng được trong sandbox gVisor.
const shellCommand = `{ mkdir -p /run/crucible && echo $$ > "/run/crucible/term-$CRUCIBLE_TERM"; } 2>/dev/null
if [ -x /bin/bash ]; then
  if command -v script >/dev/null 2>&1; then exec script -qc "bash -l" /dev/null; fi
  exec /bin/bash -l
fi
exec /bin/sh -l`

// Attach mở shell đăng nhập có TTY (shellCommand).
func (d *Driver) Attach(ctx context.Context, handle string, cols, rows uint) (driver.Stream, error) {
	token := strings.ReplaceAll(uuid.NewString(), "-", "")
	created, err := d.cli.ExecCreate(ctx, handle, client.ExecCreateOptions{
		User: "root", TTY: true, AttachStdin: true, AttachStdout: true, AttachStderr: true,
		ConsoleSize: client.ConsoleSize{Height: rows, Width: cols},
		Env:         []string{"TERM=xterm-256color", "CRUCIBLE_TERM=" + token},
		WorkingDir:  "/root",
		Cmd:         []string{"/bin/sh", "-c", shellCommand},
	})
	if err != nil {
		return nil, fmt.Errorf("tạo shell: %w", err)
	}
	attached, err := d.cli.ExecAttach(ctx, created.ID, client.ExecAttachOptions{
		TTY: true, ConsoleSize: client.ConsoleSize{Height: rows, Width: cols},
	})
	if err != nil {
		return nil, fmt.Errorf("gắn shell: %w", err)
	}
	return &stream{d: d, handle: handle, token: token, execID: created.ID, resp: attached.HijackedResponse}, nil
}

type stream struct {
	d      *Driver
	handle string
	token  string
	execID string
	resp   client.HijackedResponse
	once   sync.Once
}

func (s *stream) Read(p []byte) (int, error)  { return s.resp.Reader.Read(p) }
func (s *stream) Write(p []byte) (int, error) { return s.resp.Conn.Write(p) }

// Close đóng kết nối và dừng shell trong môi trường (shellCommand); việc dừng chạy nền, tối đa 10 giây.
func (s *stream) Close() error {
	s.once.Do(func() {
		s.resp.Close()
		go func() {
			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
			defer cancel()
			f := "/run/crucible/term-" + s.token
			// script bỏ qua SIGHUP nên dùng KILL; PTY đóng thì nhân gửi SIGHUP tới bash và tiến trình của nó.
			T := toolsDir
			stop := `p=$(` + T + `/cat ` + f + ` 2>/dev/null) && [ -n "$p" ] && kill -KILL "$p" 2>/dev/null; ` + T + `/rm -f ` + f + `; true`
			if _, err := s.d.run(ctx, s.handle, []string{toolsDir + "/sh", "-c", stop}, nil, "/", 10*time.Second, nil); err != nil {
				s.d.log.Debug("dừng shell của terminal", "err", err)
			}
		}()
	})
	return nil
}
func (s *stream) Resize(ctx context.Context, cols, rows uint) error {
	_, err := s.d.cli.ExecResize(ctx, s.execID, client.ExecResizeOptions{Height: rows, Width: cols})
	return err
}

// Destroy xóa container, bộ chuyển tiếp và mạng riêng của phiên (nếu có); container không còn thì bỏ qua.
// orphanNetworkPrefix đánh dấu handle của mạng phiên mồ côi (không còn container nào) do List trả về.
const orphanNetworkPrefix = "network:"

func (d *Driver) Destroy(ctx context.Context, handle string) error {
	if name, ok := strings.CutPrefix(handle, orphanNetworkPrefix); ok {
		if _, err := d.cli.NetworkRemove(ctx, name, client.NetworkRemoveOptions{}); err != nil && !cerrdefs.IsNotFound(err) {
			return fmt.Errorf("xóa mạng %s: %w", name, err)
		}
		return nil
	}
	// Đọc mã phiên để dọn bộ chuyển tiếp, mạng riêng kể cả khi cấu hình máy chủ gói đã bị bỏ sau khi phiên được dựng.
	var sessionID uuid.UUID
	if insp, err := d.cli.ContainerInspect(ctx, handle, client.ContainerInspectOptions{}); err == nil && insp.Container.Config != nil {
		sessionID, _ = uuid.Parse(insp.Container.Config.Labels[LabelSession])
	}
	_, err := d.cli.ContainerRemove(ctx, handle, client.ContainerRemoveOptions{Force: true, RemoveVolumes: true})
	if err != nil && !cerrdefs.IsNotFound(err) {
		return fmt.Errorf("xóa container: %w", err)
	}
	if sessionID != uuid.Nil {
		d.cleanupMirror(ctx, sessionID)
	}
	return nil
}

// MemoryUsage trả bộ nhớ làm việc của container (không gồm page cache có thể thu hồi).
func (d *Driver) MemoryUsage(ctx context.Context, handle string) (int64, error) {
	res, err := d.cli.ContainerStats(ctx, handle, client.ContainerStatsOptions{Stream: false})
	if err != nil {
		return 0, err
	}
	defer res.Body.Close()
	var st container.StatsResponse
	if err := json.NewDecoder(res.Body).Decode(&st); err != nil {
		return 0, err
	}
	usage := st.MemoryStats.Usage
	if inactive, ok := st.MemoryStats.Stats["inactive_file"]; ok && inactive < usage {
		usage -= inactive
	}
	return int64(usage), nil
}

// Watch theo dõi sự kiện die và oom của container phiên; tự kết nối lại khi luồng sự kiện đứt.
func (d *Driver) Watch(ctx context.Context) <-chan driver.Exit {
	out := make(chan driver.Exit, 16)
	// Kết nối lại luồng sự kiện từ thời điểm sự kiện cuối đã nhận, để container dừng trong lúc luồng đứt vẫn được báo
	// (review M1, SES-S6). Mốc đầu lấy trước khi trả kênh (trước đối soát) và lùi 5 giây vì đồng hồ của máy phiên có thể
	// lệch; sự kiện trùng được tầng phiên bỏ qua vì phiên đã kết thúc.
	since := time.Now().Add(-5 * time.Second)
	go func() {
		defer close(out)
		for ctx.Err() == nil {
			f := make(client.Filters).Add("type", "container").Add("label", LabelManagedBy+"="+managedBy).
				Add("event", string(events.ActionDie), string(events.ActionOOM))
			res := d.cli.Events(ctx, client.EventsListOptions{Filters: f,
				Since: fmt.Sprintf("%d.%09d", since.Unix(), since.Nanosecond())})
		loop:
			for {
				select {
				case <-ctx.Done():
					return
				case err := <-res.Err:
					if ctx.Err() == nil {
						d.log.Warn("luồng sự kiện Docker đứt, kết nối lại", "err", err)
						time.Sleep(time.Second)
					}
					break loop
				case m := <-res.Messages:
					if m.TimeNano > 0 {
						since = time.Unix(0, m.TimeNano)
					}
					id, err := uuid.Parse(m.Actor.Attributes[LabelSession])
					if err != nil || m.Actor.Attributes[LabelRole] != "" {
						// Container phụ (bộ chuyển tiếp) dừng không phải môi trường của phiên dừng.
						continue
					}
					exit := driver.Exit{SessionID: id, OOM: m.Action == events.ActionOOM}
					if m.Action == events.ActionDie {
						exit.ExitCode, _ = strconv.Atoi(m.Actor.Attributes["exitCode"])
						if insp, err := d.cli.ContainerInspect(ctx, m.Actor.ID, client.ContainerInspectOptions{}); err == nil && insp.Container.State != nil {
							exit.OOM = insp.Container.State.OOMKilled
						}
					}
					select {
					case out <- exit:
					case <-ctx.Done():
						return
					}
				}
			}
		}
	}()
	return out
}

// List trả container phiên đang tồn tại (kể cả đã dừng).
func (d *Driver) List(ctx context.Context) ([]driver.Instance, error) {
	res, err := d.cli.ContainerList(ctx, client.ContainerListOptions{
		All: true, Filters: make(client.Filters).Add("label", LabelManagedBy+"="+managedBy),
	})
	if err != nil {
		return nil, fmt.Errorf("liệt kê container: %w", err)
	}
	var out []driver.Instance
	// Bộ chuyển tiếp, mạng riêng của phiên được xóa cùng container phiên qua Destroy. Khi container phiên không còn (lần
	// xóa trước lỗi giữa chừng) thì chúng mồ côi: trả về như môi trường đã dừng để đối soát gọi Destroy (BR-M1.12,
	// review M1 P2).
	sessions := map[uuid.UUID]bool{}
	forwarders := map[uuid.UUID]string{}
	for _, c := range res.Items {
		id, err := uuid.Parse(c.Labels[LabelSession])
		if err != nil {
			continue
		}
		if c.Labels[LabelRole] == roleForwarder {
			forwarders[id] = c.ID
		} else if c.Labels[LabelRole] == "" {
			sessions[id] = true
		}
	}
	for id, h := range forwarders {
		if !sessions[id] {
			out = append(out, driver.Instance{SessionID: id, Handle: h})
		}
	}
	nets, err := d.cli.NetworkList(ctx, client.NetworkListOptions{
		Filters: make(client.Filters).Add("label", LabelManagedBy+"="+managedBy),
	})
	if err != nil {
		return nil, fmt.Errorf("liệt kê mạng: %w", err)
	}
	for _, n := range nets.Items {
		id, err := uuid.Parse(n.Labels[LabelSession])
		if err == nil && !sessions[id] && forwarders[id] == "" {
			out = append(out, driver.Instance{SessionID: id, Handle: orphanNetworkPrefix + n.Name})
		}
	}
	for _, c := range res.Items {
		id, err := uuid.Parse(c.Labels[LabelSession])
		if err != nil || c.Labels[LabelRole] != "" {
			continue
		}
		in := driver.Instance{SessionID: id, Handle: c.ID, Running: c.State == container.StateRunning}
		if !in.Running {
			// Danh sách không có OOMKilled; container đã dừng ít nên đọc chi tiết từng cái (BR-M1.17 khi đối soát).
			if insp, err := d.cli.ContainerInspect(ctx, c.ID, client.ContainerInspectOptions{}); err == nil &&
				insp.Container.State != nil {
				in.OOMKilled = insp.Container.State.OOMKilled
			}
		}
		out = append(out, in)
	}
	return out, nil
}

// tarFiles đóng gói tệp của bài lab thành luồng tar, kèm thư mục cha.
func tarFiles(files []driver.File) (io.Reader, error) {
	var buf bytes.Buffer
	tw := tar.NewWriter(&buf)
	now := time.Now()
	for _, f := range files {
		p := path.Clean(f.Path)
		if !path.IsAbs(p) || p == "/" {
			return nil, fmt.Errorf("đường dẫn tệp phải tuyệt đối: %q", f.Path)
		}
		// Không ghi mục thư mục: tar giải nén đổi quyền của thư mục đã có theo mục đó (/tmp 1777 thành 755, /root 700
		// thành 755, review M1 DRV-N3); tar của BusyBox tự tạo thư mục cha còn thiếu.
		if err := tw.WriteHeader(&tar.Header{Typeflag: tar.TypeReg, Name: strings.TrimPrefix(p, "/"),
			Mode: int64(f.Mode.Perm()), Size: int64(len(f.Content)), ModTime: now}); err != nil {
			return nil, err
		}
		if _, err := io.WriteString(tw, f.Content); err != nil {
			return nil, err
		}
	}
	if err := tw.Close(); err != nil {
		return nil, err
	}
	return &buf, nil
}

// capped giữ tối đa max byte đầu, đọc và bỏ phần còn lại để luồng không bị nghẽn.
type capped struct {
	max int
	buf bytes.Buffer
}

func (c *capped) Write(p []byte) (int, error) {
	if room := c.max - c.buf.Len(); room > 0 {
		if len(p) > room {
			c.buf.Write(p[:room])
		} else {
			c.buf.Write(p)
		}
	}
	return len(p), nil
}

func (c *capped) String() string { return c.buf.String() }

func lastLine(outputs ...string) string {
	for _, o := range outputs {
		lines := strings.Split(strings.TrimRight(o, "\n"), "\n")
		if l := strings.TrimSpace(lines[len(lines)-1]); l != "" {
			return l
		}
	}
	return "không có đầu ra"
}

var _ driver.Driver = (*Driver)(nil)
