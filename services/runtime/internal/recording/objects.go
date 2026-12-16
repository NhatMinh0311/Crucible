// Package recording ghi luồng terminal của phiên thành asciicast v2, lưu lên kho đối tượng S3 (SeaweedFS), ghép khi
// phiên kết thúc, xóa theo thời hạn giữ và phục vụ đường dẫn tải có chữ ký (spec 009, CR-MOD-M1 mục 6).
package recording

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"slices"
	"strings"
	"sync"
	"sync/atomic"

	"github.com/minio/minio-go/v7"
	"github.com/minio/minio-go/v7/pkg/credentials"
)

// ErrNotFound là đối tượng không tồn tại.
var ErrNotFound = errors.New("không có đối tượng")

// Objects là kho đối tượng của bản ghi.
type Objects interface {
	Put(ctx context.Context, key string, r io.Reader, size int64) error
	Get(ctx context.Context, key string) (io.ReadCloser, error)
	List(ctx context.Context, prefix string) ([]string, error)
	Delete(ctx context.Context, key string) error
}

// S3 là kho đối tượng qua giao diện S3.
type S3 struct {
	c      *minio.Client
	bucket string
	ready  atomic.Bool // bucket đã có
}

// NewS3 tạo kho S3 tại endpoint (ví dụ http://seaweedfs:8333). Bucket được kiểm tra và tạo ở lần ghi đầu: SeaweedFS chưa
// chạy không làm runtime-api không khởi động được (ghi phiên là tính năng phụ của terminal; review lần bốn PR #81).
func NewS3(ctx context.Context, endpoint, bucket, accessKey, secretKey string) (*S3, error) {
	secure := strings.HasPrefix(endpoint, "https://")
	host := strings.TrimPrefix(strings.TrimPrefix(endpoint, "https://"), "http://")
	c, err := minio.New(host, &minio.Options{Creds: credentials.NewStaticV4(accessKey, secretKey, ""), Secure: secure})
	if err != nil {
		return nil, fmt.Errorf("kết nối kho đối tượng: %w", err)
	}
	s := &S3{c: c, bucket: bucket}
	_ = s.ensureBucket(ctx) // lỗi thì thử lại ở lần ghi sau
	return s, nil
}

func (s *S3) ensureBucket(ctx context.Context) error {
	if s.ready.Load() {
		return nil
	}
	ok, err := s.c.BucketExists(ctx, s.bucket)
	if err != nil {
		return fmt.Errorf("kiểm tra bucket %s: %w", s.bucket, err)
	}
	if !ok {
		if err := s.c.MakeBucket(ctx, s.bucket, minio.MakeBucketOptions{}); err != nil {
			// Lượt khác vừa tạo bucket: không phải lỗi.
			if code := minio.ToErrorResponse(err).Code; code != "BucketAlreadyOwnedByYou" && code != "BucketAlreadyExists" {
				return fmt.Errorf("tạo bucket %s: %w", s.bucket, err)
			}
		}
	}
	s.ready.Store(true)
	return nil
}

// putPartSize là cỡ phần khi ghi đối tượng chưa biết kích thước. Không đặt thì minio-go chia 5 TiB cho 10000 phần và cấp
// phát một bộ đệm khoảng 537 MiB mỗi lần ghi, vượt giới hạn bộ nhớ của runtime-api (review lại PR #81).
const putPartSize = 8 << 20

// Put ghi đối tượng; size -1 khi chưa biết kích thước (ghi theo luồng, bộ đệm putPartSize).
func (s *S3) Put(ctx context.Context, key string, r io.Reader, size int64) error {
	if err := s.ensureBucket(ctx); err != nil {
		return err
	}
	opts := minio.PutObjectOptions{ContentType: "application/x-asciicast"}
	if size < 0 {
		opts.PartSize = putPartSize
	}
	_, err := s.c.PutObject(ctx, s.bucket, key, r, size, opts)
	return err
}

// Get mở đối tượng để đọc.
func (s *S3) Get(ctx context.Context, key string) (io.ReadCloser, error) {
	o, err := s.c.GetObject(ctx, s.bucket, key, minio.GetObjectOptions{})
	if err != nil {
		return nil, err
	}
	// GetObject không gọi mạng tới lần đọc đầu; Stat để báo không tồn tại ngay.
	if _, err := o.Stat(); err != nil {
		_ = o.Close()
		if minio.ToErrorResponse(err).Code == "NoSuchKey" {
			return nil, ErrNotFound
		}
		return nil, err
	}
	return o, nil
}

// List trả khóa có tiền tố, theo thứ tự từ điển.
func (s *S3) List(ctx context.Context, prefix string) ([]string, error) {
	var out []string
	for o := range s.c.ListObjects(ctx, s.bucket, minio.ListObjectsOptions{Prefix: prefix, Recursive: true}) {
		if o.Err != nil {
			return nil, o.Err
		}
		out = append(out, o.Key)
	}
	slices.Sort(out)
	return out, nil
}

// Delete xóa đối tượng; không có thì bỏ qua.
func (s *S3) Delete(ctx context.Context, key string) error {
	return s.c.RemoveObject(ctx, s.bucket, key, minio.RemoveObjectOptions{})
}

// Memory là kho đối tượng trong bộ nhớ cho kiểm thử; Fail làm mọi thao tác lỗi.
type Memory struct {
	mu   sync.Mutex
	objs map[string][]byte
	Fail bool
	// Block, khi khác nil, làm Put chờ tới khi kênh đóng (kiểm thử tải chậm).
	Block chan struct{}
	// Puts đếm số lần gọi Put.
	Puts atomic.Int64
}

var errMemoryDown = errors.New("kho đối tượng giả đang lỗi")

// NewMemory tạo kho đối tượng trong bộ nhớ.
func NewMemory() *Memory { return &Memory{objs: map[string][]byte{}} }

// SetFail bật, tắt lỗi.
func (m *Memory) SetFail(v bool) {
	m.mu.Lock()
	m.Fail = v
	m.mu.Unlock()
}

func (m *Memory) Put(_ context.Context, key string, r io.Reader, _ int64) error {
	m.Puts.Add(1)
	m.mu.Lock()
	block := m.Block
	m.mu.Unlock()
	if block != nil {
		<-block
	}
	b, err := io.ReadAll(r)
	if err != nil {
		return err
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.Fail {
		return errMemoryDown
	}
	m.objs[key] = b
	return nil
}

func (m *Memory) Get(_ context.Context, key string) (io.ReadCloser, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.Fail {
		return nil, errMemoryDown
	}
	b, ok := m.objs[key]
	if !ok {
		return nil, ErrNotFound
	}
	return io.NopCloser(bytes.NewReader(b)), nil
}

func (m *Memory) List(_ context.Context, prefix string) ([]string, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.Fail {
		return nil, errMemoryDown
	}
	var out []string
	for k := range m.objs {
		if strings.HasPrefix(k, prefix) {
			out = append(out, k)
		}
	}
	slices.Sort(out)
	return out, nil
}

func (m *Memory) Delete(_ context.Context, key string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.Fail {
		return errMemoryDown
	}
	delete(m.objs, key)
	return nil
}

// SetBlock đặt kênh chặn Put.
func (m *Memory) SetBlock(c chan struct{}) {
	m.mu.Lock()
	m.Block = c
	m.mu.Unlock()
}

// Bytes trả nội dung đối tượng (kiểm thử).
func (m *Memory) Bytes(key string) []byte {
	m.mu.Lock()
	defer m.mu.Unlock()
	return append([]byte(nil), m.objs[key]...)
}
