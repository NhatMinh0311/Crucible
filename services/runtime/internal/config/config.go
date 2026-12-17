// Package config đọc cấu hình triển khai từ biến môi trường (CR-MOD-M1 mục 12).
package config

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

// Config là cấu hình của runtime-api. Giá trị mặc định trỏ tới dịch vụ phụ thuộc của dev/compose.yaml.
type Config struct {
	Driver string
	Port   int
	// MetricsPort phục vụ /metrics, chỉ trong mạng nội bộ của compose (spec 011 FR-001); 0 thì tắt.
	MetricsPort         int
	DBURL               string
	AMQPURL             string
	EventsExchange      string
	EventsSource        string
	OIDCIssuer          string
	OIDCAudience        string
	OIDCJWKSURL         string
	TerminalPublicURL   string
	SetupTimeout        time.Duration
	ProvisionTimeout    time.Duration
	AllowedCapabilities []string
	ToolsImage          string
	SessionRuntime      string
	SandboxOverhead     int64
	LabReservedMemory   int64
	// LabLostAfter: thời gian Docker Engine của máy phiên không phản hồi trước khi coi là mất kết nối (BR-M1.11).
	LabLostAfter    time.Duration
	MirrorContainer string
	MirrorNetwork   string
	AllowedOrigins  []string
	ImagePrefixes   []string
	// Ghi phiên (spec 009): S3Endpoint rỗng thì tắt (máy phát triển không chạy SeaweedFS).
	S3Endpoint      string
	S3Bucket        string
	S3AccessKey     string
	S3SecretKey     string
	RecordingURLKey []byte
	PublicBaseURL   string
}

// Load đọc cấu hình; trả lỗi khi giá trị không hợp lệ.
func Load() (Config, error) {
	c := Config{
		Driver:         env("RUNTIME_DRIVER", "docker"),
		DBURL:          env("DB_URL", "postgres://runtime:runtime-dev@localhost:5432/runtime?sslmode=disable"),
		AMQPURL:        env("AMQP_URL", "amqp://crucible:rabbitmq-dev@localhost:5672/"),
		EventsExchange: env("EVENTS_EXCHANGE", "crucible.events"),
		EventsSource:   env("EVENTS_SOURCE", "/crucible/runtime-api"),
		OIDCIssuer:     env("OIDC_ISSUER", "http://localhost:8180/realms/crucible"),
		OIDCAudience:   env("OIDC_AUDIENCE", "runtime-api"),
		// Địa chỉ JWKS khi dịch vụ chạy trong container không tới được Keycloak qua địa chỉ issuer (localhost).
		OIDCJWKSURL: env("OIDC_JWKS_URL", strings.TrimSuffix(env("OIDC_ISSUER", "http://localhost:8180/realms/crucible"), "/")+
			"/protocol/openid-connect/certs"),
		TerminalPublicURL: env("TERMINAL_PUBLIC_URL", "ws://localhost:8081/v1/terminal"),
		ToolsImage:        env("TOOLS_IMAGE", "ghcr.io/nhatminh0311/crucible/tools:1.2.0"),
		SessionRuntime:    env("SESSION_RUNTIME", "runc"),
		MirrorContainer:   env("MIRROR_CONTAINER", ""),
		MirrorNetwork:     env("MIRROR_NETWORK", "crucible-mirror-net"),
		S3Endpoint:        env("S3_ENDPOINT", ""),
		S3Bucket:          env("S3_BUCKET", "recordings"),
		S3AccessKey:       env("S3_ACCESS_KEY", ""),
		S3SecretKey:       env("S3_SECRET_KEY", ""),
		RecordingURLKey:   []byte(env("RECORDING_URL_KEY", "")),
		PublicBaseURL:     env("PUBLIC_BASE_URL", "http://localhost:8081"),
	}
	// Khóa ký đường dẫn tải bản ghi phải đủ dài khi bật ghi phiên (spec 009 FR-011).
	if c.S3Endpoint != "" && len(c.RecordingURLKey) < 32 {
		return c, fmt.Errorf("RECORDING_URL_KEY: cần ít nhất 32 byte khi đặt S3_ENDPOINT")
	}
	var err error
	if c.Port, err = strconv.Atoi(env("PORT", "8081")); err != nil {
		return c, fmt.Errorf("PORT: %w", err)
	}
	if c.MetricsPort, err = strconv.Atoi(env("METRICS_PORT", "9464")); err != nil {
		return c, fmt.Errorf("METRICS_PORT: %w", err)
	}
	if c.SetupTimeout, err = time.ParseDuration(env("SETUP_TIMEOUT", "60s")); err != nil {
		return c, fmt.Errorf("SETUP_TIMEOUT: %w", err)
	}
	if c.ProvisionTimeout, err = time.ParseDuration(env("PROVISION_TIMEOUT", "5m")); err != nil {
		return c, fmt.Errorf("PROVISION_TIMEOUT: %w", err)
	}
	if c.SandboxOverhead, err = ParseBytes(env("SANDBOX_OVERHEAD_MEMORY", "0")); err != nil {
		return c, fmt.Errorf("SANDBOX_OVERHEAD_MEMORY: %w", err)
	}
	if c.LabLostAfter, err = time.ParseDuration(env("LAB_LOST_AFTER", "45s")); err != nil || c.LabLostAfter <= 0 || c.LabLostAfter > 50*time.Second {
		return c, fmt.Errorf("LAB_LOST_AFTER phải trong (0, 50s] để cùng chu kỳ theo dõi 10 giây không vượt 60 giây (AC-R4.1)")
	}
	if c.LabReservedMemory, err = ParseBytes(env("LAB_RESERVED_MEMORY", "2GiB")); err != nil {
		return c, fmt.Errorf("LAB_RESERVED_MEMORY: %w", err)
	}
	// Mặc định không cấp capability; chỉ cấp khi phiên chạy trong gVisor (BR-M1.26, ADR-0016).
	for _, v := range strings.Split(env("SESSION_ALLOWED_CAPABILITIES", ""), ",") {
		if v = strings.TrimSpace(v); v != "" {
			c.AllowedCapabilities = append(c.AllowedCapabilities, v)
		}
	}
	// Image bài lab được phép (CR-DOC-03 mục 3.4, ENVIRONMENT_NOT_ALLOWED; CR-DOC-05 session-image-allowlist).
	// Tiền tố phải kết thúc bằng "/": tiền tố "ghcr.io/x/labs" cũng khớp kho khác như "ghcr.io/x/labs-khac/...".
	for _, v := range strings.Split(env("SESSION_IMAGE_PREFIXES", "ghcr.io/nhatminh0311/crucible-labs/"), ",") {
		if v = strings.TrimSpace(v); v != "" {
			if !strings.HasSuffix(v, "/") {
				return c, fmt.Errorf("SESSION_IMAGE_PREFIXES: tiền tố %q phải kết thúc bằng /", v)
			}
			c.ImagePrefixes = append(c.ImagePrefixes, v)
		}
	}
	// Origin của giao diện được mở terminal WebSocket; mặc định cho máy phát triển.
	for _, v := range strings.Split(env("TERMINAL_ALLOWED_ORIGINS", "localhost:*,127.0.0.1:*"), ",") {
		if v = strings.TrimSpace(v); v != "" {
			c.AllowedOrigins = append(c.AllowedOrigins, v)
		}
	}
	if c.Driver != "docker" {
		return c, fmt.Errorf("RUNTIME_DRIVER phải là docker, nhận %q", c.Driver)
	}
	return c, nil
}

// ParseBytes đọc dung lượng dạng số byte hoặc có hậu tố KiB, MiB, GiB (ví dụ 64MiB).
func ParseBytes(v string) (int64, error) {
	units := []struct {
		suffix string
		mult   int64
	}{{"GiB", 1 << 30}, {"MiB", 1 << 20}, {"KiB", 1 << 10}, {"B", 1}}
	mult := int64(1)
	for _, u := range units {
		if strings.HasSuffix(v, u.suffix) {
			v, mult = strings.TrimSuffix(v, u.suffix), u.mult
			break
		}
	}
	n, err := strconv.ParseInt(strings.TrimSpace(v), 10, 64)
	if err != nil || n < 0 {
		return 0, fmt.Errorf("dung lượng không hợp lệ %q (ví dụ 64MiB)", v)
	}
	return n * mult, nil
}

func env(key, def string) string {
	if v, ok := os.LookupEnv(key); ok && v != "" {
		return v
	}
	return def
}
