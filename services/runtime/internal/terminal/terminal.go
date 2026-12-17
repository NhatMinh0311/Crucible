// Package terminal phục vụ terminal WebSocket theo CR-DOC-03 mục 6: vé dùng một lần, một kết nối tương tác mỗi phiên,
// kết nối xem chỉ nhận đầu ra, khung trạng thái từ máy chủ. Terminal chạy trong runtime-api (ADR-0006).
package terminal

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/recording"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Subprotocol và mã đóng (CR-DOC-03 mục 6).
const (
	Subprotocol = "crucible.terminal.v1"

	CloseEnded       websocket.StatusCode = 1000
	CloseBadTicket   websocket.StatusCode = 4001
	CloseNoSession   websocket.StatusCode = 4004
	CloseReplaced    websocket.StatusCode = 4009
	CloseRestarting  websocket.StatusCode = 4010
	pingInterval                          = 20 * time.Second
	pongTimeout                           = 60 * time.Second
	replaySize                            = 64 << 10
	maxShellRestarts                      = 20
	// maxInputFrame là khung lớn nhất nhận từ kết nối tương tác; mặc định 32 KiB của thư viện làm đóng kết nối (1009)
	// khi học viên dán đoạn văn bản dài.
	maxInputFrame = 1 << 20
	// endedTTL giữ dấu phiên đã kết thúc để kết nối đến muộn (vé còn hạn 30 giây) không tạo lại phòng.
	endedTTL = 10 * time.Minute
)

// Handler là http.Handler của /v1/terminal và đồng thời là session.Notifier.
type Handler struct {
	Store          *store.Store
	Sessions       *session.Service
	Driver         driver.Driver
	Events         events.Writer
	OriginPatterns []string
	Log            *slog.Logger
	// Recorder ghi bản ghi phiên (spec 009); nil thì tắt ghi phiên.
	Recorder *recording.Recorder

	lineLimit *recording.Limiter

	mu    sync.Mutex
	rooms map[uuid.UUID]*room
	ended map[uuid.UUID]time.Time
	// senders: hàng đợi gửi khung trạng thái của từng phiên, chạy nền theo đúng thứ tự gọi.
	senders map[uuid.UUID]chan func()
	// joined chạy sau khi người xem vào phòng, trước khi ghi phần phát lại; chỉ kiểm thử đặt.
	joined func()
}

type room struct {
	interactive *websocket.Conn
	viewers     map[*websocket.Conn]*viewer
	replay      []byte
}

// viewer giữ thứ tự ghi tới một kết nối xem: phần phát lại được ghi xong trước đầu ra mới.
type viewer struct {
	mu sync.Mutex
	c  *websocket.Conn
}

// join trả phòng của phiên, tạo khi chưa có; trả nil khi phiên đã kết thúc (CloseSession đã chạy). Gọi khi giữ h.mu.
func (h *Handler) join(id uuid.UUID) *room {
	if _, ok := h.ended[id]; ok {
		return nil
	}
	if h.rooms == nil {
		h.rooms = map[uuid.UUID]*room{}
	}
	r, ok := h.rooms[id]
	if !ok {
		r = &room{viewers: map[*websocket.Conn]*viewer{}}
		h.rooms[id] = r
	}
	return r
}

func (h *Handler) conns(id uuid.UUID) []*websocket.Conn {
	h.mu.Lock()
	defer h.mu.Unlock()
	r, ok := h.rooms[id]
	if !ok {
		return nil
	}
	var out []*websocket.Conn
	if r.interactive != nil {
		out = append(out, r.interactive)
	}
	for c := range r.viewers {
		out = append(out, c)
	}
	return out
}

func writeJSON(ctx context.Context, c *websocket.Conn, v any) error {
	b, err := json.Marshal(v)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	return c.Write(ctx, websocket.MessageText, b)
}

// sendQueue là số khung chờ gửi tối đa của một phiên; đầy thì khung mới bị bỏ (khung trạng thái thưa, vài giây một
// khung, nên chỉ đầy khi kết nối treo).
const sendQueue = 64

// enqueue đưa việc gửi vào hàng đợi của phiên; last đóng hàng đợi sau việc này. Gửi chạy nền để kết nối chậm không làm
// chậm vòng Run của session.Service, và tuần tự để khung tới đúng thứ tự gọi (review PR #74).
func (h *Handler) enqueue(id uuid.UUID, f func(), last bool) {
	h.mu.Lock()
	defer h.mu.Unlock()
	ch, ok := h.senders[id]
	if !ok {
		if _, ended := h.ended[id]; ended && !last {
			return
		}
		if h.senders == nil {
			h.senders = map[uuid.UUID]chan func(){}
		}
		ch = make(chan func(), sendQueue)
		h.senders[id] = ch
		go func() {
			for f := range ch {
				f()
			}
		}()
	}
	select {
	case ch <- f:
	default:
		if last {
			// Khung closing và đóng kết nối không được bỏ: closeShell dựa vào CloseSession để đóng kết nối.
			go f()
		} else {
			h.Log.Warn("bỏ khung trạng thái vì hàng đợi gửi đầy", "session", id)
		}
	}
	if last {
		close(ch)
		delete(h.senders, id)
	}
}

// Notify gửi khung trạng thái tới mọi kết nối của phiên.
func (h *Handler) Notify(id uuid.UUID, frame any) {
	conns := h.conns(id)
	if len(conns) == 0 {
		return
	}
	h.enqueue(id, func() {
		for _, c := range conns {
			_ = writeJSON(context.Background(), c, frame)
		}
	}, false)
}

func (h *Handler) isEnded(id uuid.UUID) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	_, ok := h.ended[id]
	return ok
}

// CloseSession gửi khung closing rồi đóng mọi kết nối của phiên đã kết thúc. Phòng bị xóa và phiên được đánh dấu đã
// kết thúc để kết nối đến sau không tạo lại phòng.
func (h *Handler) CloseSession(id uuid.UUID, reason string) {
	h.mu.Lock()
	now := time.Now()
	if h.ended == nil {
		h.ended = map[uuid.UUID]time.Time{}
	}
	for k, t := range h.ended {
		if now.Sub(t) > endedTTL {
			delete(h.ended, k)
		}
	}
	h.ended[id] = now
	h.mu.Unlock()
	if h.Recorder != nil {
		// Ghép bản ghi chạy nền: đẩy phần còn đệm, ghép, phát runtime.recording.available (spec 009 FR-004).
		go func() {
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Minute)
			defer cancel()
			if err := h.Recorder.Finish(ctx, id); err != nil {
				h.Log.Warn("ghép bản ghi phiên", "session", id, "err", err)
			}
		}()
	}
	conns := h.conns(id)
	h.mu.Lock()
	delete(h.rooms, id)
	h.mu.Unlock()
	// Ghi khung closing và đóng kết nối sau các khung đang chờ của phiên; Notify gọi sau đó bị bỏ vì phiên đã kết thúc.
	h.enqueue(id, func() {
		for _, c := range conns {
			_ = writeJSON(context.Background(), c, map[string]any{"type": "closing", "reason": reason})
			_ = c.Close(CloseEnded, reason)
		}
	}, true)
}

// Shutdown báo mọi kết nối máy chủ đang dừng (mã 4010) để giao diện kết nối lại.
func (h *Handler) Shutdown() {
	h.mu.Lock()
	var all []*websocket.Conn
	for _, r := range h.rooms {
		if r.interactive != nil {
			all = append(all, r.interactive)
		}
		for c := range r.viewers {
			all = append(all, c)
		}
	}
	h.mu.Unlock()
	for _, c := range all {
		_ = c.Close(CloseRestarting, "server restarting")
	}
}

func clientIP(r *http.Request) string {
	if f := r.Header.Get("X-Forwarded-For"); f != "" {
		return strings.TrimSpace(strings.Split(f, ",")[0])
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func (h *Handler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	c, err := websocket.Accept(w, r, &websocket.AcceptOptions{
		Subprotocols: []string{Subprotocol}, OriginPatterns: h.OriginPatterns,
	})
	if err != nil {
		return
	}
	ctx := r.Context()
	ticket, err := store.ConsumeTicket(ctx, h.Store.Pool, r.URL.Query().Get("ticket"))
	if err != nil {
		_ = c.Close(CloseBadTicket, "invalid ticket")
		return
	}
	sess, err := h.Sessions.Get(ctx, ticket.SessionID)
	if err != nil || (sess.Phase != store.PhaseReady && sess.Phase != store.PhaseExpiring) || sess.ContainerID == nil {
		_ = c.Close(CloseNoSession, "session not active")
		return
	}
	err = h.Store.InTx(ctx, func(tx pgx.Tx) error {
		_, err := h.Events.Write(ctx, tx, events.TerminalConnected, sess.ID.String(), map[string]any{
			"sessionId": sess.ID, "mode": ticket.Mode, "userId": ticket.UserID, "clientIp": clientIP(r),
			"connectedAt": time.Now().UTC(), "labels": sess.Labels,
		})
		return err
	})
	if err != nil {
		h.Log.Warn("ghi sự kiện terminal.connected", "session", sess.ID, "err", err)
	}
	_ = writeJSON(ctx, c, session.StatusFrame(sess))

	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	go h.keepAlive(ctx, c, cancel)
	if ticket.Mode == string(api.VIEW) {
		h.serveViewer(ctx, sess.ID, c)
		return
	}
	h.serveInteractive(ctx, sess, c)
}

// keepAlive gửi ping mỗi 20 giây; không có pong sau 60 giây thì đóng kết nối.
func (h *Handler) keepAlive(ctx context.Context, c *websocket.Conn, cancel context.CancelFunc) {
	t := time.NewTicker(pingInterval)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			pctx, pcancel := context.WithTimeout(ctx, pongTimeout)
			err := c.Ping(pctx)
			pcancel()
			if err != nil && ctx.Err() == nil {
				_ = c.Close(websocket.StatusGoingAway, "ping timeout")
				cancel()
				return
			}
		}
	}
}

// connected tăng crucible_terminal_connections{mode} và trả hàm giảm lại khi kết nối đóng.
func connected(mode api.TerminalTicketMode) func() {
	g := metrics.TerminalConnections.WithLabelValues(string(mode))
	g.Inc()
	return g.Dec
}

func (h *Handler) serveViewer(ctx context.Context, id uuid.UUID, c *websocket.Conn) {
	defer connected(api.VIEW)()
	v := &viewer{c: c}
	// Khóa người xem trước khi vào phòng: đầu ra mới phát trong lúc ghi phần phát lại phải chờ, không đến trước.
	v.mu.Lock()
	h.mu.Lock()
	rm := h.join(id)
	if rm == nil {
		h.mu.Unlock()
		v.mu.Unlock()
		_ = c.Close(CloseNoSession, "session not active")
		return
	}
	replay := append([]byte(nil), rm.replay...)
	rm.viewers[c] = v
	joined := h.joined
	h.mu.Unlock()
	if joined != nil {
		joined()
	}
	defer func() {
		h.mu.Lock()
		if r, ok := h.rooms[id]; ok {
			delete(r.viewers, c)
		}
		h.mu.Unlock()
	}()
	if len(replay) > 0 {
		// Có thời hạn như các lần ghi của broadcast: broadcast chờ v.mu, nên người xem không đọc làm đứng đầu ra của học
		// viên nếu lần ghi này chờ vô hạn (review PR #74). Hết hạn thì thư viện đóng kết nối người xem.
		wctx, cancel := context.WithTimeout(ctx, 2*time.Second)
		_ = c.Write(wctx, websocket.MessageBinary, replay)
		cancel()
	}
	v.mu.Unlock()
	// Kết nối xem không gửi dữ liệu vào terminal; vòng đọc chỉ để xử lý ping và đóng kết nối.
	for {
		if _, _, err := c.Read(ctx); err != nil {
			return
		}
	}
}

type resize struct {
	Type string `json:"type"`
	Cols uint   `json:"cols"`
	Rows uint   `json:"rows"`
}

func (h *Handler) serveInteractive(ctx context.Context, sess *store.Session, c *websocket.Conn) {
	defer connected(api.INTERACTIVE)()
	id := sess.ID
	c.SetReadLimit(maxInputFrame)
	h.mu.Lock()
	rm := h.join(id)
	if rm == nil {
		h.mu.Unlock()
		_ = c.Close(CloseNoSession, "session not active")
		return
	}
	old := rm.interactive
	rm.interactive = c
	h.mu.Unlock()
	if old != nil {
		_ = old.Close(CloseReplaced, "replaced by newer connection") // BR-M1.14
	}
	defer func() {
		h.mu.Lock()
		if r, ok := h.rooms[id]; ok && r.interactive == c {
			r.interactive = nil
		}
		h.mu.Unlock()
	}()

	var (
		smu    sync.Mutex
		stream driver.Stream
		size   = resize{Cols: 80, Rows: 24}
	)
	current := func() driver.Stream {
		smu.Lock()
		defer smu.Unlock()
		return stream
	}
	open := func() error {
		smu.Lock()
		sz := size
		smu.Unlock()
		st, err := h.Driver.Attach(ctx, *sess.ContainerID, sz.Cols, sz.Rows)
		if err != nil {
			return err
		}
		smu.Lock()
		stream = st
		smu.Unlock()
		return nil
	}
	if err := open(); err != nil {
		h.Log.Warn("mở shell", "session", id, "err", err)
		h.closeShell(id, c, "cannot open shell")
		return
	}
	if h.Recorder != nil {
		h.Recorder.Resize(id, size.Cols, size.Rows)
	}
	var lines recording.Lines // tái dựng dòng lệnh của kết nối này
	defer func() {
		if st := current(); st != nil {
			_ = st.Close()
		}
	}()

	// Đầu ra của shell tới trình duyệt và người xem. Shell thoát (học viên gõ exit) thì mở shell mới.
	go func() {
		buf := make([]byte, 32<<10)
		for restarts := 0; ctx.Err() == nil; {
			n, err := current().Read(buf)
			if n > 0 {
				h.broadcast(ctx, id, c, buf[:n])
				if h.Recorder != nil {
					h.Recorder.Output(id, buf[:n])
				}
			}
			if err == nil {
				continue
			}
			if ctx.Err() != nil || !errors.Is(err, io.EOF) || restarts >= maxShellRestarts {
				h.closeShell(id, c, "shell closed")
				return
			}
			restarts++
			_ = current().Close()
			if err := open(); err != nil {
				h.closeShell(id, c, "cannot open shell")
				return
			}
		}
	}()

	for {
		typ, data, err := c.Read(ctx)
		if err != nil {
			return
		}
		switch typ {
		case websocket.MessageBinary:
			h.Sessions.Touch(id)
			// Lỗi ghi khi shell vừa thoát và đang được mở lại thì bỏ khung này, không đóng kết nối; shell hỏng hẳn thì
			// vòng đọc đầu ra đóng kết nối.
			_, _ = current().Write(data)
			if sess.RecordInput {
				h.recordInput(ctx, sess, &lines, data)
			}
		case websocket.MessageText:
			var m resize
			if json.Unmarshal(data, &m) == nil && m.Type == "resize" && m.Cols > 0 && m.Rows > 0 {
				smu.Lock()
				size = m
				smu.Unlock()
				_ = current().Resize(ctx, m.Cols, m.Rows)
				if h.Recorder != nil {
					h.Recorder.Resize(id, m.Cols, m.Rows)
				}
			}
		}
	}
}

// closeShell đóng kết nối tương tác khi shell không mở lại được. Phiên đã kết thúc thì để CloseSession gửi closing và
// đóng với mã 1000: shell hỏng lúc đó do container đang bị xóa, không phải lỗi môi trường (review PR #74).
func (h *Handler) closeShell(id uuid.UUID, c *websocket.Conn, reason string) {
	if h.isEnded(id) {
		return
	}
	_ = c.Close(CloseNoSession, reason)
}

func (h *Handler) limiter() *recording.Limiter {
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.lineLimit == nil {
		h.lineLimit = &recording.Limiter{PerSecond: 5}
	}
	return h.lineLimit
}

// recordInput ghi đầu vào vào bản ghi và phát runtime.terminal.input-line cho từng dòng đã tái dựng, tối đa 5 sự kiện
// mỗi giây mỗi phiên (spec 009 FR-008, FR-009). Chỉ gọi với phiên recordInput (phiên thi).
func (h *Handler) recordInput(ctx context.Context, sess *store.Session, lines *recording.Lines, data []byte) {
	if h.Recorder != nil {
		h.Recorder.Input(sess.ID, data)
	}
	for _, l := range lines.Feed(data, time.Now().UTC()) {
		if l.Text == "" {
			continue // Enter trên dòng trống: không phải lệnh, không tốn hạn mức 5 sự kiện mỗi giây
		}
		if !h.limiter().Allow(sess.ID.String(), l.EnteredAt) {
			h.Log.Warn("bỏ sự kiện dòng lệnh vượt 5 mỗi giây", "session", sess.ID)
			continue
		}
		err := h.Store.InTx(ctx, func(tx pgx.Tx) error {
			_, err := h.Events.Write(ctx, tx, events.TerminalInputLine, sess.ID.String(), map[string]any{
				"sessionId": sess.ID, "line": l.Text, "enteredAt": l.EnteredAt, "pasted": l.Pasted, "labels": sess.Labels,
			})
			return err
		})
		if err != nil {
			h.Log.Warn("ghi sự kiện dòng lệnh", "session", sess.ID, "err", err)
		}
	}
}

func (h *Handler) broadcast(ctx context.Context, id uuid.UUID, interactive *websocket.Conn, p []byte) {
	h.mu.Lock()
	rm, ok := h.rooms[id]
	if !ok {
		h.mu.Unlock()
		return // phiên đã kết thúc
	}
	rm.replay = append(rm.replay, p...)
	if over := len(rm.replay) - replaySize; over > 0 {
		rm.replay = append([]byte(nil), rm.replay[over:]...)
	}
	viewers := make([]*viewer, 0, len(rm.viewers))
	for _, v := range rm.viewers {
		viewers = append(viewers, v)
	}
	h.mu.Unlock()
	_ = interactive.Write(ctx, websocket.MessageBinary, p)
	for _, v := range viewers {
		v.mu.Lock()
		wctx, cancel := context.WithTimeout(ctx, 2*time.Second)
		_ = v.c.Write(wctx, websocket.MessageBinary, p)
		cancel()
		v.mu.Unlock()
	}
}

var _ session.Notifier = (*Handler)(nil)
