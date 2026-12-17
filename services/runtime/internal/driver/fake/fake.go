// Package fake là trình điều khiển giả trong bộ nhớ, dùng cho kiểm thử tích hợp của hàng đợi, hạn mức và đặt trước, nơi
// không cần môi trường thật.
package fake

import (
	"context"
	"errors"
	"sync"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
)

// Driver giữ các môi trường giả theo handle.
type Driver struct {
	mu             sync.Mutex
	memory         int64
	memoryErr      error
	destroyErr     error
	provisionDelay time.Duration
	envs           map[string]driver.Spec
	pulled         []string
	pullErr        error
	exits          chan driver.Exit
	// stopped: môi trường đã dừng nhưng chưa bị xóa; giá trị là cờ OOMKilled.
	stopped map[string]bool
	// cpu: tổng thời gian CPU (ns) của từng môi trường, kiểm thử đặt qua AddCPU.
	cpu map[string]uint64
}

var _ driver.Driver = (*Driver)(nil)

// New tạo trình điều khiển giả với tổng bộ nhớ của máy phiên.
func New(memory int64) *Driver {
	return &Driver{memory: memory, envs: map[string]driver.Spec{}, exits: make(chan driver.Exit, 16)}
}

// SetDestroyErr làm Destroy báo lỗi (nil: bình thường).
func (d *Driver) SetDestroyErr(err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.destroyErr = err
}

// SetMemory đổi tổng bộ nhớ; err khác nil làm MemoryTotal báo lỗi.
func (d *Driver) SetMemory(memory int64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.memory, d.memoryErr = memory, err
}

// SetProvisionDelay đặt thời gian dựng giả.
func (d *Driver) SetProvisionDelay(delay time.Duration) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.provisionDelay = delay
}

// SetPullErr làm Pull báo lỗi.
func (d *Driver) SetPullErr(err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.pullErr = err
}

// Running trả số môi trường đang tồn tại.
func (d *Driver) Running() int {
	d.mu.Lock()
	defer d.mu.Unlock()
	return len(d.envs)
}

// Pulled trả các image đã kéo theo thứ tự.
func (d *Driver) Pulled() []string {
	d.mu.Lock()
	defer d.mu.Unlock()
	return append([]string(nil), d.pulled...)
}

// Provision ghi nhận môi trường sau thời gian dựng giả.
func (d *Driver) Provision(ctx context.Context, spec driver.Spec) (string, error) {
	d.mu.Lock()
	delay := d.provisionDelay
	d.mu.Unlock()
	select {
	case <-time.After(delay):
	case <-ctx.Done():
		return "", ctx.Err()
	}
	handle := "fake-" + spec.SessionID.String()
	d.mu.Lock()
	d.envs[handle] = spec
	d.mu.Unlock()
	return handle, nil
}

// Exec trả kết quả rỗng thành công.
func (d *Driver) Exec(context.Context, string, driver.ExecSpec) (driver.ExecResult, error) {
	return driver.ExecResult{}, nil
}

// Attach không được hỗ trợ.
func (d *Driver) Attach(context.Context, string, uint, uint) (driver.Stream, error) {
	return nil, errors.New("trình điều khiển giả không có terminal")
}

// Destroy xóa môi trường.
func (d *Driver) Destroy(_ context.Context, handle string) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.destroyErr != nil {
		return d.destroyErr
	}
	delete(d.envs, handle)
	delete(d.stopped, handle)
	return nil
}

// Stats trả bộ nhớ 0 và tổng thời gian CPU kiểm thử đã cộng.
func (d *Driver) Stats(_ context.Context, handle string) (driver.Stats, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return driver.Stats{CPUNanos: d.cpu[handle]}, nil
}

// AddCPU cộng thời gian CPU đã dùng cho môi trường của phiên (giả lập tiến trình chạy).
func (d *Driver) AddCPU(handle string, ns uint64) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.cpu == nil {
		d.cpu = map[string]uint64{}
	}
	d.cpu[handle] += ns
}

// Watch trả kênh sự kiện môi trường dừng; kiểm thử gửi qua Stop.
func (d *Driver) Watch(ctx context.Context) <-chan driver.Exit {
	out := make(chan driver.Exit)
	go func() {
		defer close(out)
		for {
			select {
			case <-ctx.Done():
				return
			case e := <-d.exits:
				select {
				case out <- e:
				case <-ctx.Done():
					return
				}
			}
		}
	}()
	return out
}

// List trả các môi trường đang tồn tại.
func (d *Driver) List(context.Context) ([]driver.Instance, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	out := make([]driver.Instance, 0, len(d.envs))
	for h, s := range d.envs {
		oom, stopped := d.stopped[h]
		out = append(out, driver.Instance{SessionID: s.SessionID, Handle: h, Running: !stopped, OOMKilled: oom})
	}
	return out, nil
}

// Inject tạo ngay một môi trường mang mã phiên (không chờ độ trễ dựng), giả lập tài nguyên có sẵn trên máy phiên: mạng,
// bộ chuyển tiếp của phiên đang dựng, hoặc môi trường mồ côi.
func (d *Driver) Inject(sessionID uuid.UUID, handle string) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.envs[handle] = driver.Spec{SessionID: sessionID}
}

// MarkStopped đánh dấu môi trường đã dừng (không gửi sự kiện), như container chết khi runtime-api không chạy.
func (d *Driver) MarkStopped(handle string, oom bool) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.stopped == nil {
		d.stopped = map[string]bool{}
	}
	d.stopped[handle] = oom
}

// MemoryTotal trả tổng bộ nhớ đã đặt.
func (d *Driver) MemoryTotal(context.Context) (int64, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.memory, d.memoryErr
}

// Pull ghi nhận image.
func (d *Driver) Pull(_ context.Context, image string) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.pullErr != nil {
		return d.pullErr
	}
	d.pulled = append(d.pulled, image)
	return nil
}
