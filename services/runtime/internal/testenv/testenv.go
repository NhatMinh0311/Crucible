// Package testenv dựng PostgreSQL, RabbitMQ và SeaweedFS bằng Testcontainers cho kiểm thử tích hợp.
package testenv

import (
	"context"
	"fmt"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/testcontainers/testcontainers-go"
	tcpostgres "github.com/testcontainers/testcontainers-go/modules/postgres"
	tcrabbit "github.com/testcontainers/testcontainers-go/modules/rabbitmq"
	"github.com/testcontainers/testcontainers-go/wait"
)

// Cùng phiên bản với dev/compose.yaml.
const (
	PostgresImage = "postgres:18.6-alpine"
	RabbitImage   = "rabbitmq:4.3.6-management-alpine"
	// SeaweedImage cùng phiên bản với deploy/compose.yaml.
	SeaweedImage = "chrislusf/seaweedfs:4.48"
)

// Postgres khởi động PostgreSQL và trả chuỗi kết nối; container bị xóa khi kiểm thử kết thúc.
func Postgres(t testing.TB) string {
	t.Helper()
	ctx := context.Background()
	c, err := tcpostgres.Run(ctx, PostgresImage,
		tcpostgres.WithDatabase("runtime"), tcpostgres.WithUsername("runtime"), tcpostgres.WithPassword("runtime"),
		testcontainers.WithWaitStrategy(wait.ForLog("database system is ready to accept connections").
			WithOccurrence(2).WithStartupTimeout(60*time.Second)))
	if err != nil {
		t.Fatalf("khởi động PostgreSQL: %v", err)
	}
	t.Cleanup(func() { _ = c.Terminate(context.Background()) })
	url, err := c.ConnectionString(ctx, "sslmode=disable")
	if err != nil {
		t.Fatalf("chuỗi kết nối PostgreSQL: %v", err)
	}
	return url
}

// RabbitMQ khởi động RabbitMQ và trả URL AMQP.
func RabbitMQ(t testing.TB) string {
	t.Helper()
	ctx := context.Background()
	c, err := tcrabbit.Run(ctx, RabbitImage, tcrabbit.WithAdminUsername("crucible"), tcrabbit.WithAdminPassword("crucible"))
	if err != nil {
		t.Fatalf("khởi động RabbitMQ: %v", err)
	}
	t.Cleanup(func() { _ = c.Terminate(context.Background()) })
	url, err := c.AmqpURL(ctx)
	if err != nil {
		t.Fatalf("URL RabbitMQ: %v", err)
	}
	return fmt.Sprint(url)
}

// FreshDatabase tạo một CSDL mới trên máy chủ PostgreSQL của url và trả chuỗi kết nối tới nó, để các kiểm thử dùng
// chung một container mà không thấy dữ liệu của nhau.
func FreshDatabase(t testing.TB, url string) string {
	t.Helper()
	ctx := context.Background()
	conn, err := pgx.Connect(ctx, url)
	if err != nil {
		t.Fatalf("kết nối PostgreSQL: %v", err)
	}
	defer conn.Close(ctx)
	name := fmt.Sprintf("t_%d", time.Now().UnixNano())
	if _, err := conn.Exec(ctx, "CREATE DATABASE "+name); err != nil {
		t.Fatalf("tạo CSDL: %v", err)
	}
	cfg, err := pgx.ParseConfig(url)
	if err != nil {
		t.Fatal(err)
	}
	return fmt.Sprintf("postgres://%s:%s@%s:%d/%s?sslmode=disable", cfg.User, cfg.Password, cfg.Host, cfg.Port, name)
}

// Khóa S3 của SeaweedFS trong kiểm thử.
const (
	SeaweedAccessKey = "crucible"
	SeaweedSecretKey = "crucible-test-secret"
)

const seaweedS3Config = `{"identities": [{"name": "runtime-api", "credentials": [{"accessKey": "` + SeaweedAccessKey +
	`", "secretKey": "` + SeaweedSecretKey + `"}], "actions": ["Admin", "Read", "List", "Write"]}]}`

// SeaweedFS khởi động SeaweedFS có giao diện S3 và trả endpoint http://host:port; khóa là SeaweedAccessKey,
// SeaweedSecretKey.
func SeaweedFS(t testing.TB) string {
	t.Helper()
	ctx := context.Background()
	c, err := testcontainers.GenericContainer(ctx, testcontainers.GenericContainerRequest{
		ContainerRequest: testcontainers.ContainerRequest{
			Image: SeaweedImage, Cmd: []string{"server", "-dir=/data", "-s3", "-s3.port=8333", "-s3.config=/etc/s3.json"},
			Files: []testcontainers.ContainerFile{{Reader: strings.NewReader(seaweedS3Config), ContainerFilePath: "/etc/s3.json",
				FileMode: 0o644}},
			ExposedPorts: []string{"8333/tcp"},
			WaitingFor: wait.ForHTTP("/").WithPort("8333/tcp").WithStatusCodeMatcher(func(int) bool { return true }).
				WithStartupTimeout(90 * time.Second),
		},
		Started: true,
	})
	if err != nil {
		t.Fatalf("khởi động SeaweedFS: %v", err)
	}
	t.Cleanup(func() { _ = c.Terminate(context.Background()) })
	ep, err := c.PortEndpoint(ctx, "8333/tcp", "http")
	if err != nil {
		t.Fatalf("địa chỉ SeaweedFS: %v", err)
	}
	return ep
}
