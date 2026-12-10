package docker

import (
	"context"
	"fmt"

	cerrdefs "github.com/containerd/errdefs"
	"github.com/google/uuid"
	"github.com/moby/moby/api/types/network"
	"github.com/moby/moby/client"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
)

// Mạng riêng của phiên network: mirror (CR-MOD-M1 mục 3.2): mạng Docker internal (không có đường ra ngoài) chỉ gồm
// container phiên và máy chủ gói nội bộ với bí danh mirror. Mỗi phiên một mạng nên hai phiên không thấy nhau (I4).

// mirrorAptConf là tệp cấu hình apt ghi vào phiên mirror, để apt-get trong setup và terminal dùng máy chủ gói mà tác
// giả bài lab không cần biết địa chỉ.
var mirrorAptConf = driver.File{
	Path:    "/etc/apt/apt.conf.d/01crucible-mirror",
	Content: "Acquire::http::Proxy \"http://mirror:3142\";\n",
	Mode:    0o644,
}

func sessionNetworkName(id uuid.UUID) string { return "crucible-net-" + id.String() }

// createSessionNetwork tạo mạng của phiên và nối máy chủ gói vào; lỗi ở bước nối thì xóa mạng vừa tạo.
func (d *Driver) createSessionNetwork(ctx context.Context, id uuid.UUID) (string, error) {
	name := sessionNetworkName(id)
	if _, err := d.cli.NetworkCreate(ctx, name, client.NetworkCreateOptions{
		Driver: "bridge", Internal: true,
		Labels: map[string]string{LabelSession: id.String(), LabelManagedBy: managedBy},
	}); err != nil {
		return "", fmt.Errorf("tạo mạng %s: %w", name, err)
	}
	_, err := d.cli.NetworkConnect(ctx, name, client.NetworkConnectOptions{
		Container: d.opts.MirrorContainer, EndpointConfig: &network.EndpointSettings{Aliases: []string{"mirror"}},
	})
	if err != nil {
		d.removeSessionNetwork(context.WithoutCancel(ctx), id)
		if cerrdefs.IsNotFound(err) {
			return "", &driver.ProvisionError{Detail: fmt.Sprintf("máy phiên không có máy chủ gói nội bộ %s", d.opts.MirrorContainer)}
		}
		return "", fmt.Errorf("nối máy chủ gói %s vào %s: %w", d.opts.MirrorContainer, name, err)
	}
	return name, nil
}

// removeSessionNetwork gỡ máy chủ gói và xóa mạng của phiên; mạng không còn thì bỏ qua. Mạng sót lại do lỗi được dọn ở
// lần đối soát (BR-M1.12).
func (d *Driver) removeSessionNetwork(ctx context.Context, id uuid.UUID) {
	name := sessionNetworkName(id)
	if d.opts.MirrorContainer != "" {
		if _, err := d.cli.NetworkDisconnect(ctx, name, client.NetworkDisconnectOptions{
			Container: d.opts.MirrorContainer, Force: true,
		}); err != nil && !cerrdefs.IsNotFound(err) {
			d.log.WarnContext(ctx, "gỡ máy chủ gói khỏi mạng phiên", "network", name, "err", err)
		}
	}
	if _, err := d.cli.NetworkRemove(ctx, name, client.NetworkRemoveOptions{}); err != nil && !cerrdefs.IsNotFound(err) {
		d.log.WarnContext(ctx, "xóa mạng phiên", "network", name, "err", err)
	}
}
