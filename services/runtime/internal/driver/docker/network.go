package docker

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strconv"

	cerrdefs "github.com/containerd/errdefs"
	"github.com/google/uuid"
	"github.com/moby/moby/api/types/container"
	"github.com/moby/moby/client"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
)

// Mạng của phiên network: mirror (CR-MOD-M1 mục 3.2). Mỗi phiên có mạng Docker internal riêng (không có đường ra
// ngoài), chỉ gồm container phiên và một container chuyển tiếp chạy cùng runtime với phiên. Bộ chuyển tiếp được nối hai
// mạng trước khi khởi động: mạng của phiên và mạng nội bộ MIRROR_NETWORK chứa máy chủ gói; nó chỉ chuyển cổng 3142 tới
// máy chủ gói. gVisor không nhận mạng nối vào sandbox đang chạy (T021 trên cr-lab), nên máy chủ gói không thể nối động
// vào mạng của từng phiên.
//
// Tên mirror được ghi vào /etc/hosts của phiên (ExtraHosts) thay vì dựa vào DNS nhúng của Docker: DNS nhúng (127.0.0.11)
// cần iptables trong namespace mạng của container, gói tin từ ngăn xếp mạng riêng của gVisor không tới được.

const (
	// LabelRole đánh dấu container phụ của phiên; List và Watch bỏ qua chúng.
	LabelRole          = "crucible.dev/role"
	roleForwarder      = "mirror-forwarder"
	mirrorPort         = 3142
	forwarderMemory    = 32 << 20
	forwarderPidsLimit = 64
)

// mirrorAptConf là tệp cấu hình apt ghi vào phiên mirror, để apt-get trong setup và terminal dùng máy chủ gói mà tác
// giả bài lab không cần biết địa chỉ.
var mirrorAptConf = driver.File{
	Path:    "/etc/apt/apt.conf.d/01crucible-mirror",
	Content: "Acquire::http::Proxy \"http://mirror:3142\";\n",
	Mode:    0o644,
}

func sessionNetworkName(id uuid.UUID) string { return "crucible-net-" + id.String() }
func forwarderName(id uuid.UUID) string      { return "crucible-mirror-fwd-" + id.String() }

// setupMirror tạo mạng của phiên và bộ chuyển tiếp; trả tên mạng và địa chỉ của bộ chuyển tiếp trong mạng đó. Lỗi ở bất
// kỳ bước nào thì dọn phần đã tạo.
func (d *Driver) setupMirror(ctx context.Context, id uuid.UUID) (string, netip.Addr, error) {
	mirrorIP, err := d.containerIP(ctx, d.opts.MirrorContainer, d.opts.MirrorNetwork)
	if err != nil {
		if cerrdefs.IsNotFound(err) {
			return "", netip.Addr{}, &driver.ProvisionError{Detail: fmt.Sprintf("máy phiên không có máy chủ gói nội bộ %s", d.opts.MirrorContainer)}
		}
		return "", netip.Addr{}, err
	}
	if !mirrorIP.IsValid() {
		return "", netip.Addr{}, &driver.ProvisionError{Detail: fmt.Sprintf("máy chủ gói %s không nằm trong mạng %s", d.opts.MirrorContainer, d.opts.MirrorNetwork)}
	}

	name := sessionNetworkName(id)
	labels := map[string]string{LabelSession: id.String(), LabelManagedBy: managedBy}
	if _, err := d.cli.NetworkCreate(ctx, name, client.NetworkCreateOptions{Driver: "bridge", Internal: true, Labels: labels}); err != nil {
		return "", netip.Addr{}, fmt.Errorf("tạo mạng %s: %w", name, err)
	}
	ip, err := d.startForwarder(ctx, id, name, mirrorIP)
	if err != nil {
		d.cleanupMirror(context.WithoutCancel(ctx), id)
		return "", netip.Addr{}, err
	}
	return name, ip, nil
}

// startForwarder chạy bộ chuyển tiếp bằng crucible-relay của bộ công cụ: không quyền root, không capability, hệ thống
// tệp chỉ đọc, giới hạn bộ nhớ và số tác vụ.
// Image bộ công cụ đã có trên máy phiên (ensureTools chạy trước).
func (d *Driver) startForwarder(ctx context.Context, id uuid.UUID, sessionNet string, mirrorIP netip.Addr) (netip.Addr, error) {
	pids := int64(forwarderPidsLimit)
	port := strconv.Itoa(mirrorPort)
	created, err := d.cli.ContainerCreate(ctx, client.ContainerCreateOptions{
		Name: forwarderName(id),
		Config: &container.Config{
			Image: d.toolsImage,
			User:  "65534:65534",
			Cmd: []string{toolsImageDir + "/crucible-relay", "-listen", ":" + port,
				"-target", net.JoinHostPort(mirrorIP.String(), port)},
			Labels: map[string]string{
				LabelSession: id.String(), LabelManagedBy: managedBy, LabelRole: roleForwarder,
			},
		},
		HostConfig: &container.HostConfig{
			Runtime: d.opts.Runtime,
			Resources: container.Resources{
				Memory: forwarderMemory + d.opts.SandboxOverhead, MemorySwap: forwarderMemory + d.opts.SandboxOverhead,
				PidsLimit: &pids,
			},
			CapDrop:        []string{"ALL"},
			SecurityOpt:    []string{"no-new-privileges"},
			ReadonlyRootfs: true,
			NetworkMode:    container.NetworkMode(sessionNet),
			RestartPolicy:  container.RestartPolicy{Name: container.RestartPolicyDisabled},
		},
	})
	if err != nil {
		return netip.Addr{}, fmt.Errorf("tạo bộ chuyển tiếp: %w", err)
	}
	// Nối mạng của máy chủ gói trước khi khởi động: sandbox gVisor chỉ thấy các mạng có lúc khởi động.
	if _, err := d.cli.NetworkConnect(ctx, d.opts.MirrorNetwork, client.NetworkConnectOptions{Container: created.ID}); err != nil {
		return netip.Addr{}, fmt.Errorf("nối bộ chuyển tiếp vào %s: %w", d.opts.MirrorNetwork, err)
	}
	if _, err := d.cli.ContainerStart(ctx, created.ID, client.ContainerStartOptions{}); err != nil {
		return netip.Addr{}, fmt.Errorf("khởi động bộ chuyển tiếp: %w", err)
	}
	ip, err := d.containerIP(ctx, created.ID, sessionNet)
	if err != nil || !ip.IsValid() {
		return netip.Addr{}, fmt.Errorf("đọc địa chỉ của bộ chuyển tiếp trong %s: %v", sessionNet, err)
	}
	return ip, nil
}

// containerIP trả địa chỉ IPv4 của container trong một mạng; không nằm trong mạng thì trả địa chỉ rỗng.
func (d *Driver) containerIP(ctx context.Context, name, network string) (netip.Addr, error) {
	insp, err := d.cli.ContainerInspect(ctx, name, client.ContainerInspectOptions{})
	if err != nil {
		return netip.Addr{}, err
	}
	if insp.Container.NetworkSettings == nil {
		return netip.Addr{}, errors.New("không có thông tin mạng")
	}
	if ep := insp.Container.NetworkSettings.Networks[network]; ep != nil {
		return ep.IPAddress, nil
	}
	return netip.Addr{}, nil
}

// cleanupMirror xóa bộ chuyển tiếp và mạng của phiên; không còn thì bỏ qua. Phần sót lại do lỗi được dọn ở lần đối
// soát (BR-M1.12).
func (d *Driver) cleanupMirror(ctx context.Context, id uuid.UUID) {
	if _, err := d.cli.ContainerRemove(ctx, forwarderName(id), client.ContainerRemoveOptions{Force: true}); err != nil && !cerrdefs.IsNotFound(err) {
		d.log.WarnContext(ctx, "xóa bộ chuyển tiếp của phiên", "session", id, "err", err)
	}
	if _, err := d.cli.NetworkRemove(ctx, sessionNetworkName(id), client.NetworkRemoveOptions{}); err != nil && !cerrdefs.IsNotFound(err) {
		d.log.WarnContext(ctx, "xóa mạng phiên", "session", id, "err", err)
	}
}
