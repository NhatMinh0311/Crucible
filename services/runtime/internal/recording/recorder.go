package recording

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// RecordingAvailable là kiểu sự kiện báo bản ghi đã sẵn sàng (CR-DOC-03 mục 5.1).
const RecordingAvailable = "runtime.recording.available"

// Giới hạn đệm (spec 009 FR-003).
const (
	FlushSize = 64 << 10
	FlushAge  = 10 * time.Second
	// MaxBuffer là đệm tối đa của một phiên, TotalBuffer của mọi phiên trong một runtime-api: kho lỗi lâu thì bỏ phần cũ
	// nhất thay vì để runtime-api (256 MiB) bị giết (quyết định 16/12/2026, review lần ba PR #81).
	MaxBuffer   = 1 << 20
	TotalBuffer = 64 << 20
)

// Recorder ghi luồng terminal của các phiên. Một bản Recorder cho mỗi runtime-api.
type Recorder struct {
	Objects Objects
	Store   *store.Store
	Events  events.Writer
	Log     *slog.Logger
	// Now thay đồng hồ trong kiểm thử.
	Now func() time.Time

	mu   sync.Mutex
	recs map[uuid.UUID]*rec
	// closed: phiên đang ghép hoặc đã ghép, bỏ qua đầu ra đến sau (không tạo phần mồ côi, không gọi CSDL mỗi lần).
	closed map[uuid.UUID]time.Time
	// finishing: phiên đang được Finish; lượt Finish thứ hai cho cùng phiên trả về ngay.
	finishing map[uuid.UUID]bool
	// backoff: lần tạo bản ghi gần nhất lỗi (CSDL); tạm bỏ qua để không chặn vòng đọc của terminal mỗi lần có đầu ra.
	backoff map[uuid.UUID]time.Time
	// merging giới hạn số lượt ghép chạy cùng lúc: đóng kỳ thi kết thúc nhiều phiên một lúc, mỗi lượt ghép giữ bộ đệm
	// tải lên vài MiB.
	merging chan struct{}
	// beforeClaim chạy sau lần đọc bản ghi đầu tiên của Finish, trước khi giành lượt ghép; chỉ kiểm thử đặt.
	beforeClaim func()
	// total là tổng byte đang đệm của mọi phiên.
	total atomic.Int64
	// base là ctx của Run, dùng cho lần tải kích ngay khi đệm của một phiên đạt FlushSize.
	base atomic.Pointer[context.Context]
	// uploads giới hạn số lượt tải kích ngay chạy cùng lúc; bg chờ chúng khi dừng.
	uploads     chan struct{}
	uploadsOnce sync.Once
	bg          sync.WaitGroup
	// stopping: Run đã bắt đầu dừng, spawn không thêm lượt tải nền (bg.Go chạy song song với bg.Wait gây panic, review
	// lần sáu PR #81).
	stopMu   sync.Mutex
	stopping bool
	// lastOK là thời điểm (UnixNano) gần nhất có phần tải lên thành công: kho đã hồi phục thì phiên đang chờ thử lại
	// được tải ngay thay vì chờ hết khoảng chờ cũ.
	lastOK atomic.Int64
}

// MaxRecording là dung lượng đầu ra tối đa ghi cho một phiên. Vượt thì ngừng ghi đầu ra (ghi một dòng báo) nhưng vẫn ghi
// đầu vào và đổi kích thước, để in tràn không tắt được việc ghi phím gõ của phiên thi (review lần năm PR #81).
const MaxRecording = 256 << 20

// recordingCap là MaxRecording; kiểm thử đặt giá trị nhỏ hơn.
var recordingCap int64 = MaxRecording

// eventOverhead là chi phí bộ nhớ cố định của một sự kiện ngoài nội dung (header slice, mảng nền, phần dư khi cấp phát),
// tính vào trần đệm để trần phản ánh bộ nhớ thật khi sự kiện nhỏ (review lần bốn PR #81).
const eventOverhead = 64

// backpressureWait là thời gian tối đa vòng đọc đầu ra của terminal chờ lượt tải khi đệm gần đầy.
const backpressureWait = 2 * time.Second

// Thời hạn mỗi lần tải phần và số lượt ghép đồng thời.
const (
	putTimeout = 30 * time.Second
	maxMerges  = 2
)

// closedTTL là thời gian nhớ phiên đã ghép; sau đó đầu ra hiếm hoi còn sót được bỏ qua nhờ finished_at trong CSDL.
const closedTTL = time.Hour

type rec struct {
	mu       sync.Mutex
	id       uuid.UUID
	started  time.Time
	parts    int
	events   [][]byte // dòng sự kiện đã mã hóa, chưa tải lên
	size     int
	oldest   time.Time
	carry    []byte // byte UTF-8 chưa trọn ở cuối khối đầu ra trước
	width    uint
	height   uint
	flushing bool
	dropped  int
	// inFlight: số sự kiện bị bỏ khỏi đầu hàng đợi trong lúc đang tải; các sự kiện này thuộc phần đang tải.
	inFlight int
	// total trỏ tới tổng đệm của Recorder; retryAt, wait: chờ tăng dần sau khi tải lỗi.
	total   *atomic.Int64
	retryAt time.Time
	wait    time.Duration
	// failedAt: lần tải lỗi gần nhất; stalled: một lần ghìm tốc độ đã chờ hết thời hạn mà đệm không giảm (kho treo), không
	// ghìm nữa cho tới khi tải thành công.
	failedAt time.Time
	stalled  bool
	// written: số byte đầu ra đã ghi; capped: đã vượt MaxRecording.
	written int64
	capped  bool
}

// grow cộng delta byte vào đệm của phiên và tổng; gọi khi giữ x.mu.
func (x *rec) grow(delta int) {
	x.size += delta
	if x.total != nil {
		x.total.Add(int64(delta))
	}
}

// dropOldest bỏ sự kiện cũ nhất (nhả bộ nhớ của nó); gọi khi giữ x.mu và còn ít nhất hai sự kiện.
func (x *rec) dropOldest() {
	x.grow(-len(x.events[0]) - eventOverhead)
	x.events[0] = nil
	x.events = x.events[1:]
	x.dropped++
	if x.flushing {
		x.inFlight++
	}
}

func (r *Recorder) now() time.Time {
	if r.Now != nil {
		return r.Now()
	}
	return time.Now()
}

// get trả bộ đệm của phiên, tạo dòng bản ghi trong CSDL ở lần đầu; runtime-api khởi động lại thì đọc mốc thời gian và
// số phần đã tải để tiếp tục cùng bản ghi.
func (r *Recorder) get(ctx context.Context, id uuid.UUID) (*rec, error) {
	r.mu.Lock()
	r.init()
	if _, ok := r.closed[id]; ok {
		r.mu.Unlock()
		return nil, errFinished
	}
	if x, ok := r.recs[id]; ok {
		r.mu.Unlock()
		return x, nil
	}
	if until, ok := r.backoff[id]; ok && r.now().Before(until) {
		r.mu.Unlock()
		return nil, errBackoff
	}
	r.mu.Unlock()
	row, err := store.StartRecording(ctx, r.Store.Pool, id, r.now().UTC())
	r.mu.Lock()
	defer r.mu.Unlock()
	if err != nil {
		r.backoff[id] = r.now().Add(30 * time.Second)
		return nil, err
	}
	delete(r.backoff, id)
	if row.FinishedAt != nil {
		r.closed[id] = r.now()
		return nil, errFinished
	}
	// Finish có thể đã bắt đầu trong lúc chờ CSDL: không tạo bộ đệm cho phiên đang hoặc đã ghép.
	if _, ok := r.closed[id]; ok {
		return nil, errFinished
	}
	if x, ok := r.recs[id]; ok {
		return x, nil
	}
	x := &rec{id: id, started: row.StartedAt, parts: row.Parts, width: 80, height: 24, total: &r.total}
	r.recs[id] = x
	return x, nil
}

var (
	errFinished = errors.New("bản ghi đã ghép")
	errBackoff  = errors.New("tạm bỏ qua sau lỗi")
)

// init tạo các bản đồ và dọn phiên đã ghép lâu; gọi khi giữ r.mu.
func (r *Recorder) init() {
	if r.recs == nil {
		r.recs, r.closed = map[uuid.UUID]*rec{}, map[uuid.UUID]time.Time{}
		r.finishing, r.backoff = map[uuid.UUID]bool{}, map[uuid.UUID]time.Time{}
		r.merging = make(chan struct{}, maxMerges)
	}
	now := r.now()
	for k, t := range r.closed {
		if now.Sub(t) > closedTTL {
			delete(r.closed, k)
		}
	}
}

func (x *rec) add(at time.Time, kind, data string) {
	t := max(0, at.Sub(x.started).Seconds())
	line, _ := json.Marshal([]any{float64(int64(t*1e6)) / 1e6, kind, data})
	line = append(line, '\n')
	if len(x.events) == 0 {
		x.oldest = at
	}
	x.events = append(x.events, line)
	x.grow(len(line) + eventOverhead)
	// Kho đối tượng lỗi lâu: bỏ sự kiện cũ nhất thay vì dùng bộ nhớ không giới hạn (FR-003).
	for x.size > MaxBuffer && len(x.events) > 1 {
		x.dropOldest()
	}
}

// utf8Text ghép phần dư của khối trước, giữ lại byte chưa trọn ở cuối, thay byte sai bằng U+FFFD.
func (x *rec) utf8Text(p []byte) string {
	data := append(x.carry, p...)
	x.carry = nil
	// Tối đa 3 byte cuối có thể là phần đầu của một ký tự nhiều byte chưa nhận đủ.
	for n := 1; n <= 3 && n <= len(data); n++ {
		b := data[len(data)-n]
		if utf8.RuneStart(b) {
			if !utf8.FullRune(data[len(data)-n:]) {
				x.carry = append([]byte(nil), data[len(data)-n:]...)
				data = data[:len(data)-n]
			}
			break
		}
	}
	return strings.ToValidUTF8(string(data), "�")
}

// record ghi một sự kiện; throttle: được ghìm tốc độ (chỉ đầu ra, phím gõ và đổi kích thước không bao giờ chờ).
func (r *Recorder) record(id uuid.UUID, throttle bool, fn func(x *rec, at time.Time)) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	x, err := r.get(ctx, id)
	if err != nil {
		if !errors.Is(err, errFinished) && !errors.Is(err, errBackoff) {
			r.Log.Warn("bắt đầu bản ghi", "session", id, "err", err)
		}
		return
	}
	x.mu.Lock()
	// Ghìm tốc độ: kho khỏe mà đệm đã quá nửa trần thì chờ lượt tải (tối đa backpressureWait) thay vì bỏ đầu ra; phiên
	// in tràn chậm lại theo tốc độ tải. Kho đang lỗi, đang chờ thử lại, hoặc một lần chờ trước đã hết hạn mà đệm không
	// giảm (kho treo) thì không chờ; add bỏ phần cũ nhất (FR-003, review lần năm PR #81).
	if throttle && r.base.Load() != nil && x.size >= MaxBuffer/2 && r.healthy(x) {
		deadline := time.Now().Add(backpressureWait)
		for x.size >= MaxBuffer/2 && r.healthy(x) && time.Now().Before(deadline) {
			if !x.flushing {
				x.mu.Unlock()
				r.spawn(x, true)
				x.mu.Lock()
			}
			x.mu.Unlock()
			time.Sleep(2 * time.Millisecond)
			x.mu.Lock()
		}
		if x.size >= MaxBuffer/2 {
			x.stalled = true
		}
	}
	fn(x, r.now())
	// Đệm đạt 64 KB thì tải ngay cho riêng phiên này, không chờ nhịp mỗi giây của Run: phiên in hơn 1 MB trong một giây
	// từng mất đầu ra dù kho khỏe (review lần bốn PR #81, FR-003).
	kick := x.size >= FlushSize && !x.flushing && r.healthy(x)
	x.mu.Unlock()
	if kick {
		r.spawn(x, false)
	}
	if r.total.Load() > TotalBuffer {
		r.shrink()
	}
}

// healthy cho biết được tải hoặc ghìm tốc độ cho phiên: không treo, và đã hết thời gian chờ thử lại hoặc kho đã có phần
// tải thành công sau lần lỗi của phiên. Gọi khi giữ x.mu.
func (r *Recorder) healthy(x *rec) bool {
	if x.stalled {
		return false
	}
	return !r.now().Before(x.retryAt) || r.lastOK.Load() > x.failedAt.UnixNano()
}

// spawn chạy một lượt tải nền cho phiên, tối đa 8 lượt cùng lúc; đầy thì bỏ (nhịp mỗi giây của Run tải sau).
func (r *Recorder) spawn(x *rec, force bool) {
	base := r.base.Load()
	if base == nil {
		return
	}
	r.uploadsOnce.Do(func() { r.uploads = make(chan struct{}, 8) })
	r.stopMu.Lock()
	defer r.stopMu.Unlock()
	if r.stopping {
		return // lượt đẩy cuối của Run tải phần còn lại
	}
	select {
	case r.uploads <- struct{}{}:
	default:
		return
	}
	r.bg.Go(func() {
		defer func() { <-r.uploads }()
		if err := r.flush(*base, x, force); err != nil {
			r.Log.Warn("tải bản ghi", "session", x.id, "err", err)
		}
	})
}

// Output ghi đầu ra của terminal (sự kiện "o"), tối đa MaxRecording byte mỗi phiên.
func (r *Recorder) Output(id uuid.UUID, p []byte) {
	r.record(id, true, func(x *rec, at time.Time) {
		if x.capped {
			return
		}
		if x.written+int64(len(p)) > recordingCap {
			x.capped = true
			x.add(at, "o", "\r\n[crucible: bản ghi đạt giới hạn 256 MiB, đầu ra sau đây không được ghi]\r\n")
			r.Log.Warn("bản ghi phiên đạt giới hạn dung lượng", "session", x.id)
			return
		}
		x.written += int64(len(p))
		if s := x.utf8Text(p); s != "" {
			x.add(at, "o", s)
		}
	})
}

// Input ghi đầu vào của học viên (sự kiện "i"); chỉ gọi với phiên recordInput (FR-002).
func (r *Recorder) Input(id uuid.UUID, p []byte) {
	r.record(id, false, func(x *rec, at time.Time) {
		x.add(at, "i", strings.ToValidUTF8(string(p), "�"))
	})
}

// Resize ghi kích thước terminal (sự kiện "r"); lần đầu của bản ghi chỉ đặt kích thước cho header.
func (r *Recorder) Resize(id uuid.UUID, cols, rows uint) {
	r.record(id, false, func(x *rec, at time.Time) {
		if x.parts == 0 && len(x.events) == 0 {
			x.width, x.height = cols, rows
			return
		}
		x.add(at, "r", fmt.Sprintf("%dx%d", cols, rows))
	})
}

// shrink bỏ phần cũ nhất của phiên đang đệm nhiều nhất cho tới khi tổng đệm không vượt TotalBuffer. Giữ r.mu khi duyệt
// và khóa lần lượt từng phiên (thứ tự r.mu → rec.mu như mọi nơi khác).
func (r *Recorder) shrink() {
	for r.total.Load() > TotalBuffer {
		r.mu.Lock()
		var big *rec
		bigSize := 0
		for _, x := range r.recs {
			x.mu.Lock()
			if x.size > bigSize && len(x.events) > 1 {
				big, bigSize = x, x.size
			}
			x.mu.Unlock()
		}
		r.mu.Unlock()
		if big == nil {
			return
		}
		big.mu.Lock()
		for big.size > bigSize/2 && len(big.events) > 1 && r.total.Load() > TotalBuffer {
			big.dropOldest()
		}
		big.mu.Unlock()
	}
}

func partKey(id uuid.UUID, n int) string { return fmt.Sprintf("recordings/%s/%06d.part", id, n) }
func castKey(id uuid.UUID) string        { return "recordings/" + id.String() + ".cast" }

// flush tải các sự kiện đang đệm thành một phần. force: tải cả khi chưa đủ 64 KB hoặc 10 giây, kể cả phần chỉ có header.
func (r *Recorder) flush(ctx context.Context, x *rec, force bool) error {
	x.mu.Lock()
	due := x.size >= FlushSize || (len(x.events) > 0 && r.now().Sub(x.oldest) >= FlushAge)
	// Sau lần tải lỗi chờ tăng dần (2 giây tới 30 giây) thay vì dựng lại phần mỗi giây, trừ khi kho đã có phần tải thành
	// công sau lần lỗi đó; force (ghép, dừng) vẫn thử ngay.
	if !force && r.now().Before(x.retryAt) && r.lastOK.Load() <= x.failedAt.UnixNano() {
		due = false
	}
	if x.flushing || (!due && !force) || (len(x.events) == 0 && x.parts > 0) {
		x.mu.Unlock()
		return nil
	}
	x.flushing = true
	x.inFlight = 0
	n, part := len(x.events), x.parts
	var buf bytes.Buffer
	buf.Grow(x.size + 256)
	if part == 0 {
		hdr, _ := json.Marshal(map[string]any{"version": 2, "width": x.width, "height": x.height,
			"timestamp": x.started.Unix(), "env": map[string]string{"TERM": "xterm-256color"}})
		buf.Write(append(hdr, '\n'))
	}
	for _, e := range x.events[:n] {
		buf.Write(e)
	}
	dropped := x.dropped
	x.dropped = 0
	x.mu.Unlock()
	if dropped > 0 {
		r.Log.Warn("bỏ sự kiện bản ghi vì kho đối tượng lỗi lâu", "session", x.id, "events", dropped)
	}

	pctx, cancel := context.WithTimeout(ctx, putTimeout)
	err := r.Objects.Put(pctx, partKey(x.id, part), bytes.NewReader(buf.Bytes()), int64(buf.Len()))
	cancel()
	if err == nil {
		err = store.SetRecordingParts(ctx, r.Store.Pool, x.id, part+1)
	}
	x.mu.Lock()
	defer x.mu.Unlock()
	x.flushing = false
	inFlight := x.inFlight
	x.inFlight = 0
	if err != nil {
		x.wait = min(max(2*x.wait, 2*time.Second), 30*time.Second)
		x.retryAt = r.now().Add(x.wait)
		x.failedAt = r.now()
		return fmt.Errorf("tải phần %d của bản ghi: %w", part, err)
	}
	x.wait, x.retryAt, x.stalled = 0, time.Time{}, false
	r.lastOK.Store(r.now().UnixNano())
	x.parts = part + 1
	// Sự kiện mới đến trong lúc tải nằm sau phần đã tải. Sự kiện bị bỏ khỏi đầu hàng đợi trong lúc tải thuộc phần đã tải,
	// nên chỉ còn n - inFlight sự kiện của phần đó trong hàng đợi (review PR #81: từng xóa nhầm sự kiện mới).
	sent := min(max(0, n-inFlight), len(x.events))
	for _, e := range x.events[:sent] {
		x.grow(-len(e) - eventOverhead)
	}
	clear(x.events[:sent]) // nhả bộ nhớ của sự kiện đã tải
	x.events = x.events[sent:]
	if len(x.events) > 0 {
		x.oldest = r.now()
	}
	return nil
}

// Run tải các phần đến hạn mỗi giây cho tới khi ctx kết thúc, rồi đẩy hết phần còn đệm (dừng có kiểm soát, FR-005).
func (r *Recorder) Run(ctx context.Context) {
	r.base.Store(&ctx)
	t := time.NewTicker(time.Second)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			// Chờ các lượt tải nền đang dở (bị hủy cùng ctx) tối đa 2 giây để lượt đẩy cuối không bỏ qua phiên đang tải.
			r.stopMu.Lock()
			r.stopping = true
			r.stopMu.Unlock()
			waited := make(chan struct{})
			go func() { r.bg.Wait(); close(waited) }()
			select {
			case <-waited:
			case <-time.After(2 * time.Second):
			}
			// 6 giây: cộng 2 giây chờ và 12 giây dừng máy chủ HTTP vẫn trong stop_grace_period 25 giây của compose.
			fctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
			r.flushAll(fctx, true)
			cancel()
			return
		case <-t.C:
			r.flushAll(ctx, false)
		}
	}
}

func (r *Recorder) flushAll(ctx context.Context, force bool) {
	r.mu.Lock()
	all := make([]*rec, 0, len(r.recs))
	for _, x := range r.recs {
		all = append(all, x)
	}
	r.mu.Unlock()
	// Tải song song có giới hạn: kho chậm không làm mỗi vòng kéo dài theo số phiên.
	sem := make(chan struct{}, 4)
	var wg sync.WaitGroup
	for _, x := range all {
		x.mu.Lock()
		empty := len(x.events) == 0
		x.mu.Unlock()
		if force && empty {
			continue
		}
		sem <- struct{}{}
		wg.Go(func() {
			defer func() { <-sem }()
			if err := r.flush(ctx, x, force); err != nil {
				r.Log.Warn("tải bản ghi", "session", x.id, "err", err)
			}
		})
	}
	wg.Wait()
}

// Finish đẩy phần còn đệm, ghép các phần thành recordings/<id>.cast, ghi CSDL và phát runtime.recording.available trong
// cùng transaction, rồi xóa các phần (FR-004). Phiên không có bản ghi thì bỏ qua. Gọi lại an toàn.
func (r *Recorder) Finish(ctx context.Context, id uuid.UUID) error {
	row, err := store.GetRecording(ctx, r.Store.Pool, id)
	if errors.Is(err, store.ErrNotFound) {
		return nil
	}
	if err != nil {
		return err
	}
	if row.FinishedAt != nil {
		return nil
	}
	if r.beforeClaim != nil {
		r.beforeClaim()
	}
	// Một lượt Finish cho mỗi phiên; từ lúc này đầu ra mới của phiên bị bỏ qua để không tải phần sau khi đã liệt kê.
	r.mu.Lock()
	r.init()
	if r.finishing[id] {
		r.mu.Unlock()
		return nil
	}
	r.finishing[id] = true
	r.closed[id] = r.now()
	delete(r.backoff, id)
	merging := r.merging
	r.mu.Unlock()
	defer func() {
		r.mu.Lock()
		delete(r.finishing, id)
		r.mu.Unlock()
	}()
	select {
	case merging <- struct{}{}:
		defer func() { <-merging }()
	case <-ctx.Done():
		return ctx.Err()
	}
	// Đọc lại sau khi giành lượt ghép: lượt khác có thể vừa ghép xong (review lại PR #81, K1).
	row, err = store.GetRecording(ctx, r.Store.Pool, id)
	if err != nil {
		return err
	}
	if row.FinishedAt != nil {
		return nil
	}
	r.mu.Lock()
	x, ok := r.recs[id]
	r.mu.Unlock()
	if !ok {
		x = &rec{id: id, started: row.StartedAt, parts: row.Parts, width: 80, height: 24, total: &r.total}
	}
	for attempt := 0; ; {
		x.mu.Lock()
		pending := len(x.events) > 0 || x.parts == 0
		busy := x.flushing
		x.mu.Unlock()
		if !pending {
			break
		}
		if busy { // lượt tải của Run đang chạy: chờ thay vì quay vòng
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-time.After(50 * time.Millisecond):
			}
			continue
		}
		if err := r.flush(ctx, x, true); err != nil {
			if attempt++; attempt >= 3 {
				return err
			}
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-time.After(time.Second):
			}
		}
	}
	keys, err := r.Objects.List(ctx, "recordings/"+id.String()+"/")
	if err != nil {
		return fmt.Errorf("liệt kê phần của bản ghi: %w", err)
	}
	x.mu.Lock()
	parts := x.parts
	x.mu.Unlock()
	if len(keys) < parts {
		// Thiếu phần đã ghi nhận (lượt ghép khác đã xóa, kho lỗi): không ghi đè bản ghi bằng nội dung thiếu.
		return fmt.Errorf("bản ghi có %d phần, kho chỉ còn %d", parts, len(keys))
	}
	// Ghép bằng luồng: phần được đọc lần lượt và ghi thẳng vào đối tượng mới, không nạp cả bản ghi vào bộ nhớ.
	pr, pw := io.Pipe()
	sizeCh := make(chan int64, 1)
	go func() {
		var size int64
		defer func() { sizeCh <- size }()
		for _, k := range keys {
			rc, err := r.Objects.Get(ctx, k)
			if err != nil {
				pw.CloseWithError(err)
				return
			}
			n, err := io.Copy(pw, rc)
			_ = rc.Close()
			size += n
			if err != nil {
				pw.CloseWithError(err)
				return
			}
		}
		_ = pw.Close()
	}()
	if err := r.Objects.Put(ctx, castKey(id), pr, -1); err != nil {
		_ = pr.CloseWithError(err)
		<-sizeCh
		return fmt.Errorf("ghép bản ghi: %w", err)
	}
	size := <-sizeCh
	err = r.Store.InTx(ctx, func(tx pgx.Tx) error {
		cur, err := store.LockRecording(ctx, tx, id)
		if err != nil || cur.FinishedAt != nil {
			return err
		}
		sess, err := store.GetSession(ctx, tx, id)
		if err != nil {
			return err
		}
		end := r.now().UTC()
		if sess.EndedAt != nil {
			end = *sess.EndedAt
		}
		duration := max(0, int(end.Sub(cur.StartedAt).Round(time.Second)/time.Second))
		if err := store.FinishRecording(ctx, tx, id, r.now().UTC(), duration, size); err != nil {
			return err
		}
		_, err = r.Events.Write(ctx, tx, RecordingAvailable, id.String(), map[string]any{
			"sessionId": id, "durationSeconds": duration, "labels": sess.Labels,
		})
		return err
	})
	if err != nil {
		return fmt.Errorf("ghi bản ghi đã ghép: %w", err)
	}
	for _, k := range keys {
		if err := r.Objects.Delete(ctx, k); err != nil {
			r.Log.Warn("xóa phần của bản ghi", "key", k, "err", err)
		}
	}
	r.mu.Lock()
	delete(r.recs, id)
	r.mu.Unlock()
	// Đầu ra đến muộn còn trong đệm không được tải nữa (phiên đã ghép): trả lại phần của nó trong tổng đệm.
	x.mu.Lock()
	x.grow(-x.size)
	x.events = nil
	x.mu.Unlock()
	return nil
}

// FinishPending ghép bản ghi của các phiên đã kết thúc mà chưa ghép (runtime-api dừng giữa chừng, FR-005).
func (r *Recorder) FinishPending(ctx context.Context) {
	ids, err := store.UnfinishedRecordings(ctx, r.Store.Pool)
	if err != nil {
		r.Log.Warn("đọc bản ghi chưa ghép", "err", err)
		return
	}
	for _, id := range ids {
		// Mỗi lượt ghép có thời hạn: kho treo giữa chừng không làm kẹt tác vụ định kỳ.
		fctx, cancel := context.WithTimeout(ctx, 5*time.Minute)
		if err := r.Finish(fctx, id); err != nil {
			r.Log.Warn("ghép bản ghi", "session", id, "err", err)
		}
		cancel()
	}
}

// Expire xóa bản ghi quá thời hạn giữ (FR-010).
func (r *Recorder) Expire(ctx context.Context, examDays, otherDays int) {
	ids, err := store.ExpiredRecordings(ctx, r.Store.Pool, r.now().UTC(), examDays, otherDays)
	if err != nil {
		r.Log.Warn("đọc bản ghi quá hạn", "err", err)
		return
	}
	for _, id := range ids {
		if err := r.Objects.Delete(ctx, castKey(id)); err != nil {
			r.Log.Warn("xóa bản ghi quá hạn", "session", id, "err", err)
			continue
		}
		if err := store.MarkRecordingDeleted(ctx, r.Store.Pool, id, r.now().UTC()); err != nil {
			r.Log.Warn("ghi bản ghi đã xóa", "session", id, "err", err)
		}
	}
}

// Open mở bản ghi đã ghép để tải; bản ghi chưa có, chưa ghép hoặc đã xóa trả store.ErrNotFound.
func (r *Recorder) Open(ctx context.Context, id uuid.UUID) (io.ReadCloser, *store.Recording, error) {
	row, err := store.GetRecording(ctx, r.Store.Pool, id)
	if err != nil {
		return nil, nil, err
	}
	if row.FinishedAt == nil || row.DeletedAt != nil {
		return nil, nil, store.ErrNotFound
	}
	rc, err := r.Objects.Get(ctx, castKey(id))
	if errors.Is(err, ErrNotFound) {
		return nil, nil, store.ErrNotFound
	}
	return rc, row, err
}
