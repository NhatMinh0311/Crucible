package terminal

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/prometheus/client_golang/prometheus/testutil"

	"github.com/coder/websocket"
	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver/fake"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// stream là shell giả: đầu ra do kiểm thử ghi vào out, đầu vào gom vào in.
type stream struct {
	r      *io.PipeReader
	out    *io.PipeWriter
	mu     sync.Mutex
	in     bytes.Buffer
	closed atomic.Bool
}

func (s *stream) Read(p []byte) (int, error) { return s.r.Read(p) }
func (s *stream) Write(p []byte) (int, error) {
	if s.closed.Load() {
		return 0, io.ErrClosedPipe
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.in.Write(p)
}
func (s *stream) Close() error {
	s.closed.Store(true)
	_ = s.out.Close()
	return nil
}
func (s *stream) Resize(context.Context, uint, uint) error { return nil }
func (s *stream) input() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.in.String()
}

// shells mở shell giả, có thể chậm để mô phỏng exec mới.
type shells struct {
	*fake.Driver
	fail    atomic.Bool // Attach lỗi, như khi container đang bị xóa
	delay   time.Duration
	mu      sync.Mutex
	streams []*stream
}

func (d *shells) Attach(context.Context, string, uint, uint) (driver.Stream, error) {
	if d.fail.Load() {
		return nil, io.ErrClosedPipe
	}
	time.Sleep(d.delay)
	r, w := io.Pipe()
	s := &stream{r: r, out: w}
	d.mu.Lock()
	d.streams = append(d.streams, s)
	d.mu.Unlock()
	return s, nil
}

func (d *shells) last() *stream {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.streams[len(d.streams)-1]
}

func (d *shells) count() int {
	d.mu.Lock()
	defer d.mu.Unlock()
	return len(d.streams)
}

type env struct {
	t   *testing.T
	h   *Handler
	drv *shells
	id  uuid.UUID
	srv *httptest.Server
}

func newEnv(t *testing.T) *env {
	drv := &shells{Driver: fake.New(1 << 30)}
	h := &Handler{Driver: drv, Sessions: session.New(nil, drv, slog.Default(), session.Options{}), Log: slog.Default()}
	e := &env{t: t, h: h, drv: drv, id: uuid.New()}
	cid := "c1"
	sess := &store.Session{ID: e.id, ContainerID: &cid}
	e.srv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		c, err := websocket.Accept(w, r, nil)
		if err != nil {
			return
		}
		if r.URL.Query().Get("mode") == "view" {
			h.serveViewer(r.Context(), e.id, c)
			return
		}
		h.serveInteractive(r.Context(), sess, c)
	}))
	t.Cleanup(e.srv.Close)
	return e
}

func (e *env) dial(mode string) *websocket.Conn {
	e.t.Helper()
	c, _, err := websocket.Dial(context.Background(), "ws"+strings.TrimPrefix(e.srv.URL, "http")+"/?mode="+mode, nil)
	if err != nil {
		e.t.Fatal(err)
	}
	c.SetReadLimit(1 << 20)
	e.t.Cleanup(func() { _ = c.CloseNow() })
	return c
}

func eventually(t *testing.T, what string, ok func() bool) {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for !ok() {
		if time.Now().After(deadline) {
			t.Fatal(what)
		}
		time.Sleep(10 * time.Millisecond)
	}
}

// CR-MOD-M1 mục 6, xem trực tiếp: người xem nhận phần phát lại rồi mới tới đầu ra mới, kể cả khi đầu ra mới được phát
// ngay lúc người xem vừa vào phòng (review M1, P2).
func TestViewerReplayInOrder(t *testing.T) {
	e := newEnv(t)
	ic := e.dial("interactive")
	go func() { // trình duyệt của học viên luôn đọc đầu ra
		for {
			if _, _, err := ic.Read(context.Background()); err != nil {
				return
			}
		}
	}()
	eventually(t, "shell chưa mở", func() bool { return e.drv.count() == 1 })
	if _, err := e.drv.last().out.Write([]byte("CU")); err != nil {
		t.Fatal(err)
	}
	eventually(t, "chưa có phần phát lại", func() bool {
		e.h.mu.Lock()
		defer e.h.mu.Unlock()
		return e.h.rooms[e.id] != nil && string(e.h.rooms[e.id].replay) == "CU"
	})
	e.h.mu.Lock()
	e.h.joined = func() {
		// Đầu ra mới phát đúng lúc người xem vừa vào phòng, trước khi phần phát lại được ghi.
		go e.h.broadcast(context.Background(), e.id, ic, []byte("MOI"))
		time.Sleep(200 * time.Millisecond)
	}
	e.h.mu.Unlock()
	v := e.dial("view")
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	var got []string
	for len(got) < 2 {
		_, b, err := v.Read(ctx)
		if err != nil {
			t.Fatalf("người xem: %v (đã nhận %v)", err, got)
		}
		got = append(got, string(b))
	}
	if got[0] != "CU" || got[1] != "MOI" {
		t.Errorf("thứ tự người xem nhận: %v, mong đợi [CU MOI]", got)
	}
}

// Phiên đã kết thúc: kết nối đến sau không tạo lại phòng, đầu ra còn sót không tạo lại phòng (review M1, P2 rò room).
func TestNoRoomAfterSessionClosed(t *testing.T) {
	e := newEnv(t)
	e.h.CloseSession(e.id, "EXPIRED")
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	v := e.dial("view")
	_, _, err := v.Read(ctx)
	if websocket.CloseStatus(err) != CloseNoSession {
		t.Errorf("người xem sau khi phiên kết thúc: %v", err)
	}
	c := e.dial("interactive")
	_, _, err = c.Read(ctx)
	if websocket.CloseStatus(err) != CloseNoSession {
		t.Errorf("kết nối tương tác sau khi phiên kết thúc: %v", err)
	}
	e.h.broadcast(context.Background(), e.id, c, []byte("x"))
	e.h.mu.Lock()
	n := len(e.h.rooms)
	e.h.mu.Unlock()
	if n != 0 {
		t.Errorf("còn %d phòng sau khi phiên kết thúc", n)
	}
}

// Dán đoạn văn bản lớn hơn 32 KiB không làm đóng kết nối (review M1, P2).
func TestLargePaste(t *testing.T) {
	e := newEnv(t)
	c := e.dial("interactive")
	eventually(t, "shell chưa mở", func() bool { return e.drv.count() == 1 })
	paste := strings.Repeat("a", 200<<10)
	if err := c.Write(context.Background(), websocket.MessageBinary, []byte(paste)); err != nil {
		t.Fatal(err)
	}
	eventually(t, "shell không nhận đủ đoạn dán", func() bool { return len(e.drv.last().input()) == len(paste) })
	// Kết nối vẫn mở: khung tiếp theo vẫn tới shell.
	if err := c.Write(context.Background(), websocket.MessageBinary, []byte("b")); err != nil {
		t.Fatalf("kết nối bị đóng sau khi dán: %v", err)
	}
	eventually(t, "kết nối bị đóng sau khi dán", func() bool { return len(e.drv.last().input()) == len(paste)+1 })
}

// Học viên gõ trong lúc shell vừa thoát và đang mở lại: kết nối không bị đóng, phím gõ sau đó tới shell mới (review M1,
// P2 đua khi mở lại shell).
func TestTypingWhileShellRestarts(t *testing.T) {
	e := newEnv(t)
	e.drv.delay = 0
	c := e.dial("interactive")
	eventually(t, "shell chưa mở", func() bool { return e.drv.count() == 1 })
	e.drv.delay = 300 * time.Millisecond
	_ = e.drv.last().Close() // học viên gõ exit
	time.Sleep(50 * time.Millisecond)
	if err := c.Write(context.Background(), websocket.MessageBinary, []byte("ls\r")); err != nil {
		t.Fatal(err)
	}
	eventually(t, "shell mới chưa mở", func() bool { return e.drv.count() == 2 })
	eventually(t, "phím gõ không tới shell mới", func() bool {
		_ = c.Write(context.Background(), websocket.MessageBinary, []byte("p"))
		return strings.Contains(e.drv.last().input(), "p")
	})
}

// Notify, CloseSession không chặn vòng Run của session.Service khi một kết nối không nhận dữ liệu (review M1, P2).
func TestNotifyDoesNotBlock(t *testing.T) {
	e := newEnv(t)
	c := e.dial("interactive") // trình duyệt treo: không đọc gì
	eventually(t, "shell chưa mở", func() bool { return e.drv.count() == 1 })
	// Đầu ra lớn làm đầy bộ đệm TCP; lần ghi của máy chủ chiếm khóa ghi của kết nối và chờ.
	go func() { _, _ = e.drv.last().out.Write(make([]byte, 64<<20)) }()
	time.Sleep(300 * time.Millisecond)
	start := time.Now()
	e.h.Notify(e.id, map[string]any{"type": "expiring"})
	e.h.CloseSession(e.id, "EXPIRED")
	if d := time.Since(start); d > 200*time.Millisecond {
		t.Errorf("Notify, CloseSession chặn %v", d)
	}
	_ = c.CloseNow()
}

// CR-DOC-03 mục 6: phiên kết thúc thì giao diện nhận closing rồi mã 1000, kể cả khi container bị xóa ngay sau đó làm
// shell không mở lại được (review PR #74: từng đóng bằng 4004).
func TestCloseSessionCodeWhenShellDies(t *testing.T) {
	for range 20 {
		e := newEnv(t)
		c := e.dial("interactive")
		eventually(t, "shell chưa mở", func() bool { return e.drv.count() == 1 })
		e.h.CloseSession(e.id, "EXPIRED")
		e.drv.fail.Store(true)
		_ = e.drv.last().Close() // container bị xóa
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		var frames []string
		var err error
		for {
			var b []byte
			_, b, err = c.Read(ctx)
			if err != nil {
				break
			}
			frames = append(frames, string(b))
		}
		cancel()
		if websocket.CloseStatus(err) != CloseEnded || len(frames) == 0 || !strings.Contains(frames[len(frames)-1], "closing") {
			t.Fatalf("mong đợi closing rồi 1000, nhận khung %v, lỗi %v", frames, err)
		}
	}
}

// Khung trạng thái tới đúng thứ tự gọi Notify (review PR #74).
func TestNotifyOrder(t *testing.T) {
	e := newEnv(t)
	c := e.dial("interactive")
	eventually(t, "shell chưa mở", func() bool { return e.drv.count() == 1 })
	const n = 50
	for i := range n {
		e.h.Notify(e.id, map[string]any{"type": "status", "i": i})
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	for want := 0; want < n; {
		typ, b, err := c.Read(ctx)
		if err != nil {
			t.Fatalf("sau %d khung: %v", want, err)
		}
		if typ != websocket.MessageText {
			continue
		}
		var m struct {
			I int `json:"i"`
		}
		if err := json.Unmarshal(b, &m); err != nil {
			t.Fatal(err)
		}
		if m.I != want {
			t.Fatalf("khung thứ %d mang số %d", want, m.I)
		}
		want++
	}
}

// Người xem không đọc (mạng treo) không làm đứng đầu ra của học viên: phần phát lại ghi có thời hạn (review PR #74).
func TestSlowViewerDoesNotStallStudent(t *testing.T) {
	e := newEnv(t)
	// Bộ đệm TCP nhỏ ở cả hai phía để phần phát lại 64 KiB không vừa bộ đệm khi người xem không đọc.
	e.srv.Close()
	e.srv = httptest.NewUnstartedServer(e.srv.Config.Handler)
	e.srv.Config.ConnState = func(c net.Conn, st http.ConnState) {
		if tc, ok := c.(*net.TCPConn); ok && st == http.StateNew {
			_ = tc.SetWriteBuffer(2048)
		}
	}
	e.srv.Start()
	t.Cleanup(e.srv.Close)
	ic := e.dial("interactive")
	echo := make(chan []byte, 64)
	go func() {
		for {
			_, b, err := ic.Read(context.Background())
			if err != nil {
				return
			}
			echo <- b
		}
	}()
	eventually(t, "shell chưa mở", func() bool { return e.drv.count() == 1 })
	sh := e.drv.last()
	if _, err := sh.out.Write(bytes.Repeat([]byte("x"), 64<<10)); err != nil {
		t.Fatal(err)
	}
	for got := 0; got < 64<<10; got += len(<-echo) {
	}
	dialer := &net.Dialer{}
	client := &http.Client{Transport: &http.Transport{DialContext: func(ctx context.Context, n, a string) (net.Conn, error) {
		c, err := dialer.DialContext(ctx, n, a)
		if tc, ok := c.(*net.TCPConn); ok {
			_ = tc.SetReadBuffer(2048)
		}
		return c, err
	}}}
	v, _, err := websocket.Dial(context.Background(), "ws"+strings.TrimPrefix(e.srv.URL, "http")+"/?mode=view",
		&websocket.DialOptions{HTTPClient: client})
	if err != nil {
		t.Fatal(err)
	}
	defer v.CloseNow() // người xem không bao giờ đọc
	time.Sleep(100 * time.Millisecond)
	for i := range 5 {
		start := time.Now()
		if _, err := sh.out.Write([]byte{'a' + byte(i)}); err != nil {
			t.Fatal(err)
		}
		select {
		case <-echo:
		case <-time.After(5 * time.Second):
			t.Fatalf("đầu ra thứ %d của học viên không tới sau 5 giây", i)
		}
		if d := time.Since(start); d > 3*time.Second {
			t.Errorf("đầu ra thứ %d trễ %v", i, d)
		}
	}
}

// spec 011 FR-002: crucible_terminal_connections theo chế độ tăng khi mở kết nối, giảm khi đóng.
func TestConnectionsMetric(t *testing.T) {
	e := newEnv(t)
	gauge := func(mode string) float64 {
		return testutil.ToFloat64(metrics.TerminalConnections.WithLabelValues(mode))
	}
	// Kết nối của kiểm thử trước đóng không đồng bộ: chờ bộ đếm về 0 rồi mới đo.
	eventually(t, "kết nối của kiểm thử trước chưa đóng hết", func() bool { return gauge("INTERACTIVE") == 0 && gauge("VIEW") == 0 })
	inter, view := 0.0, 0.0
	c := e.dial("interactive")
	v := e.dial("view")
	eventually(t, "kết nối chưa được đếm", func() bool { return gauge("INTERACTIVE") == inter+1 && gauge("VIEW") == view+1 })
	_ = c.Close(websocket.StatusNormalClosure, "")
	_ = v.Close(websocket.StatusNormalClosure, "")
	eventually(t, "kết nối đã đóng vẫn được đếm", func() bool { return gauge("INTERACTIVE") == inter && gauge("VIEW") == view })
}
