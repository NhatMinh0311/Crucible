package recording

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

type clock struct{ t atomic.Int64 }

func (c *clock) now() time.Time          { return time.Unix(0, c.t.Load()).UTC() }
func (c *clock) advance(d time.Duration) { c.t.Add(int64(d)) }

func newRecorder(t *testing.T, st *store.Store, objs Objects, clk *clock) *Recorder {
	return &Recorder{Objects: objs, Store: st, Events: events.Writer{Source: "/test"}, Log: slog.Default(), Now: clk.now}
}

func newSession(t *testing.T, st *store.Store, priority string) uuid.UUID {
	t.Helper()
	id := uuid.New()
	err := store.InsertSession(context.Background(), st.Pool, &store.Session{ID: id, OwnerUserID: uuid.New(),
		Priority: priority, Profile: "small", Image: "img/lab:1", QuotaAccountRef: "class:rec",
		Labels: map[string]string{"attemptId": "a1"}, Environment: []byte(`{}`), Phase: store.PhaseReady,
		CreatedAt: time.Now().UTC(), TTLMinutes: 60, IdleMinutes: 15, MemoryLimitBytes: 256 << 20})
	if err != nil {
		t.Fatal(err)
	}
	return id
}

func endSession(t *testing.T, st *store.Store, id uuid.UUID, at time.Time) {
	t.Helper()
	if _, err := st.Pool.Exec(context.Background(), `UPDATE sessions SET phase = 'TERMINATED', ended_at = $2 WHERE id = $1`,
		id, at); err != nil {
		t.Fatal(err)
	}
}

// parseCast đọc asciicast v2: header và các sự kiện.
func parseCast(t *testing.T, b []byte) (map[string]any, [][]any) {
	t.Helper()
	sc := bufio.NewScanner(bytes.NewReader(b))
	sc.Buffer(make([]byte, 1<<20), 16<<20)
	var hdr map[string]any
	var evs [][]any
	for i := 0; sc.Scan(); i++ {
		if i == 0 {
			if err := json.Unmarshal(sc.Bytes(), &hdr); err != nil {
				t.Fatalf("header: %v: %s", err, sc.Text())
			}
			continue
		}
		var e []any
		if err := json.Unmarshal(sc.Bytes(), &e); err != nil {
			t.Fatalf("sự kiện %d: %v: %s", i, err, sc.Text())
		}
		evs = append(evs, e)
	}
	return hdr, evs
}

func TestRecorder(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()
	open := func(t *testing.T) *store.Store {
		st, err := store.Open(ctx, testenv.FreshDatabase(t, pg))
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(st.Close)
		return st
	}

	t.Run("AC-R3.4 FR-002 FR-004 bản ghi đúng thứ tự, nhịp thời gian, phát recording.available", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		clk.t.Store(time.Date(2026, 12, 16, 1, 0, 0, 0, time.UTC).UnixNano())
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "PRACTICE")
		r.Resize(id, 120, 32)
		r.Output(id, []byte("$ "))
		clk.advance(1500 * time.Millisecond)
		r.Input(id, []byte("ls\r"))
		r.Output(id, []byte("ls\r\nNHIEM-VU.txt\r\n"))
		clk.advance(2 * time.Second)
		r.Resize(id, 100, 30)
		r.Output(id, []byte("ti\xe1\xba")) // "tiế" tách giữa hai khối
		r.Output(id, []byte("\xbfng Vi\xe1\xbb\x87t\xff"))
		clk.advance(10 * time.Second)
		r.flushAll(ctx, false) // đến hạn 10 giây: tải phần 0
		r.Output(id, []byte("cuối"))
		endSession(t, st, id, clk.now())
		if err := r.Finish(ctx, id); err != nil {
			t.Fatal(err)
		}
		hdr, evs := parseCast(t, objs.Bytes(castKey(id)))
		if hdr["version"] != 2.0 || hdr["width"] != 120.0 || hdr["height"] != 32.0 {
			t.Errorf("header: %v", hdr)
		}
		want := [][]any{{0.0, "o", "$ "}, {1.5, "i", "ls\r"}, {1.5, "o", "ls\r\nNHIEM-VU.txt\r\n"},
			{3.5, "r", "100x30"}, {3.5, "o", "ti"}, {3.5, "o", "ếng Việt�"}, {13.5, "o", "cuối"}}
		if len(evs) != len(want) {
			t.Fatalf("sự kiện: %v", evs)
		}
		for i := range want {
			if evs[i][0] != want[i][0] || evs[i][1] != want[i][1] || evs[i][2] != want[i][2] {
				t.Errorf("sự kiện %d: %v, mong đợi %v", i, evs[i], want[i])
			}
		}
		if keys, _ := objs.List(ctx, "recordings/"+id.String()+"/"); len(keys) != 0 {
			t.Errorf("phần chưa xóa: %v", keys)
		}
		rec, err := store.GetRecording(ctx, st.Pool, id)
		if err != nil || rec.FinishedAt == nil || *rec.DurationSeconds != 14 || *rec.SizeBytes != int64(len(objs.Bytes(castKey(id)))) {
			t.Errorf("CSDL: %+v %v", rec, err)
		}
		var typ string
		var payload []byte
		if err := st.Pool.QueryRow(ctx, `SELECT type, payload FROM crucible_outbox WHERE subject = $1`, id.String()).
			Scan(&typ, &payload); err != nil || typ != RecordingAvailable ||
			!strings.Contains(string(payload), `"durationSeconds": 14`) || !strings.Contains(string(payload), `"attemptId": "a1"`) {
			t.Errorf("sự kiện: %s %s %v", typ, payload, err)
		}
		// Gọi lại không phát thêm sự kiện.
		if err := r.Finish(ctx, id); err != nil {
			t.Fatal(err)
		}
		var n int
		_ = st.Pool.QueryRow(ctx, `SELECT count(*) FROM crucible_outbox WHERE subject = $1`, id.String()).Scan(&n)
		if n != 1 {
			t.Errorf("Finish gọi lại phát %d sự kiện", n)
		}
		rc, row, err := r.Open(ctx, id)
		if err != nil || row == nil {
			t.Fatal(err)
		}
		_ = rc.Close()
	})

	t.Run("SC-002 FR-003 kho đối tượng lỗi tạm thời không mất sự kiện, lỗi lâu thì giới hạn 1 MB mỗi phiên", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "PRACTICE")
		objs.SetFail(true)
		r.Output(id, bytes.Repeat([]byte("a"), FlushSize))
		r.flushAll(ctx, false)
		r.Output(id, []byte("sau lỗi"))
		objs.SetFail(false)
		r.flushAll(ctx, false)
		endSession(t, st, id, clk.now())
		if err := r.Finish(ctx, id); err != nil {
			t.Fatal(err)
		}
		_, evs := parseCast(t, objs.Bytes(castKey(id)))
		if len(evs) != 2 || evs[1][2] != "sau lỗi" {
			t.Fatalf("mất sự kiện khi kho lỗi: %d sự kiện", len(evs))
		}

		id2 := newSession(t, st, "PRACTICE")
		objs.SetFail(true)
		for i := range 100 {
			r.Output(id2, []byte(strings.Repeat(string(rune('A'+i%26)), 64<<10)))
		}
		r.mu.Lock()
		x := r.recs[id2]
		r.mu.Unlock()
		x.mu.Lock()
		size, first := x.size, string(x.events[0])
		x.mu.Unlock()
		if size > MaxBuffer || strings.Contains(first, `"AAAA`) {
			t.Errorf("đệm %d byte, sự kiện cũ nhất chưa bị bỏ", size)
		}
	})

	t.Run("FR-003 tổng đệm mọi phiên không vượt 64 MB khi kho lỗi", func(t *testing.T) {
		// Review lần ba PR #81: 12 phiên × 4 MB khi kho lỗi từng làm runtime-api (256 MiB) bị giết.
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		objs.SetFail(true)
		var ids []uuid.UUID
		for range 100 {
			ids = append(ids, newSession(t, st, "EXAM"))
		}
		chunk := bytes.Repeat([]byte("x"), 32<<10)
		for range 40 { // 100 phiên × 1,25 MB
			for _, id := range ids {
				r.Output(id, chunk)
			}
		}
		if tot := r.total.Load(); tot > TotalBuffer || tot < TotalBuffer-2*MaxBuffer {
			t.Errorf("tổng đệm %d MiB, mong đợi sát dưới %d MiB (bỏ vừa đủ)", tot>>20, TotalBuffer>>20)
		}
		sum := 0
		r.mu.Lock()
		for _, x := range r.recs {
			x.mu.Lock()
			if x.size > MaxBuffer {
				t.Errorf("phiên %s đệm %d byte", x.id, x.size)
			}
			sum += x.size
			x.mu.Unlock()
		}
		r.mu.Unlock()
		if int64(sum) != r.total.Load() {
			t.Errorf("tổng đệm %d lệch tổng của các phiên %d", r.total.Load(), sum)
		}
		// Kho hồi phục: đệm được tải hết, tổng về 0 (sau lần chờ tăng dần).
		objs.SetFail(false)
		clk.advance(time.Minute)
		r.flushAll(ctx, false)
		if tot := r.total.Load(); tot != 0 {
			t.Errorf("sau khi tải còn %d byte trong tổng đệm", tot)
		}
	})

	t.Run("FR-003 kho khỏe: phiên in dồn nhiều MB không mất đầu ra", func(t *testing.T) {
		// Review lần bốn PR #81: chỉ tải mỗi giây một lần nên phiên in hơn 1 MB trong một giây mất phần cũ dù kho khỏe.
		st, objs, clk := open(t), NewMemory(), &clock{}
		clk.t.Store(time.Now().UnixNano())
		r := newRecorder(t, st, objs, clk)
		rctx, cancel := context.WithCancel(ctx)
		done := make(chan struct{})
		go func() { r.Run(rctx); close(done) }()
		for r.base.Load() == nil {
			time.Sleep(time.Millisecond)
		}
		id := newSession(t, st, "EXAM")
		chunk := bytes.Repeat([]byte("z"), 32<<10)
		for range 320 { // 10 MiB liên tục
			r.Output(id, chunk)
		}
		cancel()
		<-done
		endSession(t, st, id, clk.now())
		if err := r.Finish(ctx, id); err != nil {
			t.Fatal(err)
		}
		if got := bytes.Count(objs.Bytes(castKey(id)), []byte("z")); got != 320*(32<<10) {
			t.Errorf("bản ghi có %d byte đầu ra, mong đợi %d", got, 320*(32<<10))
		}
	})

	t.Run("FR-003 tải lỗi thì chờ tăng dần, không thử lại mỗi giây", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "PRACTICE")
		objs.SetFail(true)
		r.Output(id, bytes.Repeat([]byte("a"), FlushSize))
		r.flushAll(ctx, false)
		first := objs.Puts.Load()
		clk.advance(time.Second)
		r.flushAll(ctx, false)
		if n := objs.Puts.Load(); n != first {
			t.Errorf("thử lại sau 1 giây (%d lần tải)", n-first)
		}
		clk.advance(3 * time.Second)
		r.flushAll(ctx, false)
		if n := objs.Puts.Load(); n != first+1 {
			t.Errorf("hết thời gian chờ mà không thử lại (%d lần tải)", n-first)
		}
	})

	t.Run("FR-003 kho treo: chỉ một lần đầu ra chờ, terminal không trễ mỗi lần", func(t *testing.T) {
		// Review lần năm PR #81: lượt tải treo chưa báo lỗi nên kho vẫn bị coi là khỏe, mỗi lần đầu ra chờ 2 giây.
		st, objs, clk := open(t), NewMemory(), &clock{}
		clk.t.Store(time.Now().UnixNano())
		r := newRecorder(t, st, objs, clk)
		block := make(chan struct{})
		objs.SetBlock(block)
		defer func() { objs.SetBlock(nil); close(block) }()
		rctx, cancel := context.WithCancel(ctx)
		defer cancel()
		go r.Run(rctx)
		for r.base.Load() == nil {
			time.Sleep(time.Millisecond)
		}
		id := newSession(t, st, "EXAM")
		r.Output(id, bytes.Repeat([]byte("a"), MaxBuffer/2+1))
		var slow int
		for range 20 {
			start := time.Now()
			r.Output(id, []byte("phim"))
			if time.Since(start) > 500*time.Millisecond {
				slow++
			}
		}
		if slow > 1 {
			t.Errorf("%d lần đầu ra chờ khi kho treo, mong đợi tối đa 1", slow)
		}
	})

	t.Run("FR-003 phím gõ, đổi kích thước không bị ghìm tốc độ; kho treo hồi phục thì ghìm trở lại", func(t *testing.T) {
		// Review lần sáu PR #81: Input, Resize từng chờ cùng đầu ra; tải thành công phải xóa cờ treo.
		st, objs, clk := open(t), NewMemory(), &clock{}
		clk.t.Store(time.Now().UnixNano())
		r := newRecorder(t, st, objs, clk)
		block := make(chan struct{})
		objs.SetBlock(block)
		rctx, cancel := context.WithCancel(ctx)
		defer cancel()
		go r.Run(rctx)
		for r.base.Load() == nil {
			time.Sleep(time.Millisecond)
		}
		id := newSession(t, st, "EXAM")
		r.Resize(id, 80, 24)
		r.Output(id, bytes.Repeat([]byte("a"), MaxBuffer/2+1))
		start := time.Now()
		r.Input(id, []byte("ls\r"))
		r.Resize(id, 100, 30)
		if d := time.Since(start); d > 500*time.Millisecond {
			t.Errorf("phím gõ và đổi kích thước chờ %v khi đệm gần đầy", d)
		}
		r.Output(id, []byte("x")) // một lần chờ rồi đánh dấu treo
		r.mu.Lock()
		x := r.recs[id]
		r.mu.Unlock()
		x.mu.Lock()
		stalled := x.stalled
		x.mu.Unlock()
		if !stalled {
			t.Fatal("kho treo mà phiên không bị đánh dấu treo")
		}
		objs.SetBlock(nil)
		close(block)
		deadline := time.Now().Add(10 * time.Second)
		for {
			x.mu.Lock()
			stalled = x.stalled
			x.mu.Unlock()
			if !stalled || time.Now().After(deadline) {
				break
			}
			r.Output(id, []byte("y"))
			time.Sleep(50 * time.Millisecond)
		}
		if stalled {
			t.Error("kho hồi phục, tải thành công mà phiên vẫn bị đánh dấu treo (mất ghìm tốc độ vĩnh viễn)")
		}
	})

	t.Run("FR-005 sau khi Run dừng không chạy thêm lượt tải nền", func(t *testing.T) {
		// Review lần sáu PR #81: bg.Go song song với bg.Wait lúc dừng gây panic.
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		rctx, cancel := context.WithCancel(ctx)
		done := make(chan struct{})
		go func() { r.Run(rctx); close(done) }()
		for r.base.Load() == nil {
			time.Sleep(time.Millisecond)
		}
		id := newSession(t, st, "PRACTICE")
		cancel()
		<-done
		before, _ := objs.List(ctx, "recordings/"+id.String()+"/")
		r.Output(id, bytes.Repeat([]byte("a"), 2*FlushSize))
		time.Sleep(200 * time.Millisecond)
		if after, _ := objs.List(ctx, "recordings/"+id.String()+"/"); len(after) != len(before) {
			t.Errorf("lượt tải nền chạy sau khi dừng: %d phần, trước đó %d", len(after), len(before))
		}
	})

	t.Run("FR-003 kho hồi phục: phiên đang chờ thử lại được tải ngay", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		a, b := newSession(t, st, "PRACTICE"), newSession(t, st, "PRACTICE")
		objs.SetFail(true)
		r.Output(a, bytes.Repeat([]byte("a"), FlushSize))
		r.flushAll(ctx, false) // a lỗi, chờ thử lại 2 giây
		clk.advance(100 * time.Millisecond)
		objs.SetFail(false)
		r.Output(b, bytes.Repeat([]byte("b"), FlushSize))
		r.flushAll(ctx, false) // b tải thành công, rồi a được tải ngay dù chưa hết thời gian chờ
		r.flushAll(ctx, false)
		if keys, _ := objs.List(ctx, "recordings/"+a.String()+"/"); len(keys) == 0 {
			t.Error("phiên chờ thử lại không được tải sau khi kho hồi phục")
		}
	})

	t.Run("trần dung lượng bản ghi: ngừng ghi đầu ra, vẫn ghi phím gõ", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		old := recordingCap
		recordingCap = 100 << 10
		defer func() { recordingCap = old }()
		id := newSession(t, st, "EXAM")
		for range 10 {
			r.Output(id, bytes.Repeat([]byte("y"), 32<<10))
		}
		r.Input(id, []byte("cat /etc/shadow\r"))
		endSession(t, st, id, clk.now())
		if err := r.Finish(ctx, id); err != nil {
			t.Fatal(err)
		}
		cast := objs.Bytes(castKey(id))
		if n := bytes.Count(cast, []byte("y")); n > 100<<10 {
			t.Errorf("ghi %d byte đầu ra, vượt trần", n)
		}
		if !bytes.Contains(cast, []byte("giới hạn 256 MiB")) || !bytes.Contains(cast, []byte("cat /etc/shadow")) {
			t.Errorf("thiếu dòng báo hoặc phím gõ sau khi vượt trần")
		}
	})

	t.Run("FR-003 trần đệm tính cả chi phí cố định của mỗi sự kiện", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "PRACTICE")
		r.Output(id, []byte("k"))
		before := r.total.Load()
		for range 100 {
			r.Output(id, []byte("k"))
		}
		if per := (r.total.Load() - before) / 100; per < eventOverhead {
			t.Errorf("mỗi sự kiện 1 byte chỉ tính %d byte vào đệm", per)
		}
	})

	t.Run("FR-005 khởi động lại tiếp tục số thứ tự, ghép bản ghi chưa ghép", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r1 := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "EXAM")
		r1.Output(id, []byte("trước"))
		ctx1, cancel := context.WithCancel(ctx)
		done := make(chan struct{})
		go func() { r1.Run(ctx1); close(done) }()
		cancel() // dừng có kiểm soát: đẩy phần còn đệm
		<-done
		clk.advance(5 * time.Second)
		r2 := newRecorder(t, st, objs, clk) // runtime-api khởi động lại
		r2.Output(id, []byte("sau"))
		r2.flushAll(ctx, true)
		endSession(t, st, id, clk.now())
		r3 := newRecorder(t, st, objs, clk) // chết trước khi ghép
		r3.FinishPending(ctx)
		_, evs := parseCast(t, objs.Bytes(castKey(id)))
		if len(evs) != 2 || evs[0][2] != "trước" || evs[1][2] != "sau" || evs[1][0] != 5.0 {
			t.Fatalf("bản ghi sau khởi động lại: %v", evs)
		}
	})

	t.Run("FR-010 xóa bản ghi quá thời hạn theo loại phiên", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		clk.t.Store(time.Now().UnixNano())
		r := newRecorder(t, st, objs, clk)
		exam, practice := newSession(t, st, "EXAM"), newSession(t, st, "PRACTICE")
		for _, id := range []uuid.UUID{exam, practice} {
			r.Output(id, []byte("x"))
			endSession(t, st, id, clk.now())
			if err := r.Finish(ctx, id); err != nil {
				t.Fatal(err)
			}
		}
		clk.advance(20 * 24 * time.Hour)
		r.Expire(ctx, 60, 15)
		if _, _, err := r.Open(ctx, practice); err != store.ErrNotFound {
			t.Errorf("bản ghi luyện tập quá 15 ngày chưa bị xóa: %v", err)
		}
		if rc, _, err := r.Open(ctx, exam); err != nil {
			t.Errorf("bản ghi thi 20 ngày bị xóa: %v", err)
		} else {
			_, _ = io.Copy(io.Discard, rc)
			_ = rc.Close()
		}
		r.Expire(ctx, 7, 15) // ADMIN giảm thời hạn thi: áp dụng cho bản ghi đã có
		if _, _, err := r.Open(ctx, exam); err != store.ErrNotFound {
			t.Errorf("đổi tham số không áp dụng cho bản ghi đã có: %v", err)
		}
	})

	t.Run("FR-003 sự kiện mới không mất khi đệm vượt 1 MB trong lúc đang tải", func(t *testing.T) {
		// Review PR #81: sự kiện bị bỏ khỏi đầu hàng đợi trong lúc tải từng làm flush xóa nhầm sự kiện mới.
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "PRACTICE")
		for range 60 {
			r.Output(id, bytes.Repeat([]byte("a"), 64<<10))
		}
		block := make(chan struct{})
		objs.SetBlock(block)
		done := make(chan struct{})
		go func() { r.flushAll(ctx, true); close(done) }()
		time.Sleep(100 * time.Millisecond) // lượt tải đang chờ
		for i := range 10 {
			r.Output(id, append(bytes.Repeat([]byte("b"), 64<<10), byte('0'+i)))
		}
		for i := range 5 {
			r.Output(id, []byte("moi-"+string(rune('0'+i))))
		}
		objs.SetBlock(nil)
		close(block)
		<-done
		endSession(t, st, id, clk.now())
		if err := r.Finish(ctx, id); err != nil {
			t.Fatal(err)
		}
		cast := string(objs.Bytes(castKey(id)))
		// Mọi sự kiện đến sau khi bắt đầu tải phải còn: 10 khối "b" (khối thứ i kết thúc bằng chữ số i) và 5 dòng "moi".
		for i := range 10 {
			if !strings.Contains(cast, "b"+string(rune('0'+i))+`"]`) {
				t.Errorf("mất khối mới thứ %d", i)
			}
		}
		for i := range 5 {
			if !strings.Contains(cast, "moi-"+string(rune('0'+i))) {
				t.Errorf("mất sự kiện mới thứ %d", i)
			}
		}
	})

	t.Run("FR-004 đầu ra sau khi ghép không tạo phần mồ côi, hai lượt Finish không ghi đè", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "PRACTICE")
		r.Output(id, []byte("truoc"))
		endSession(t, st, id, clk.now())
		var wg sync.WaitGroup
		for range 3 {
			wg.Go(func() {
				if err := r.Finish(ctx, id); err != nil {
					t.Error(err)
				}
			})
		}
		wg.Wait()
		r.Output(id, []byte("sau-khi-ghep")) // container chưa bị xóa vẫn in ra
		r.flushAll(ctx, true)
		if keys, _ := objs.List(ctx, "recordings/"+id.String()+"/"); len(keys) != 0 {
			t.Errorf("phần mồ côi: %v", keys)
		}
		if cast := string(objs.Bytes(castKey(id))); !strings.Contains(cast, "truoc") || strings.Contains(cast, "sau-khi-ghep") {
			t.Errorf("bản ghi: %q", cast)
		}
		var n int
		_ = st.Pool.QueryRow(ctx, `SELECT count(*) FROM crucible_outbox WHERE subject = $1`, id.String()).Scan(&n)
		if n != 1 {
			t.Errorf("phát %d sự kiện recording.available", n)
		}
	})

	t.Run("FR-004 lượt ghép đọc trạng thái cũ không ghi đè bản ghi đã ghép", func(t *testing.T) {
		// Review lại PR #81 (K1): lượt A đọc bản ghi chưa ghép, lượt B ghép xong và xóa các phần, rồi A ghép lại từ trạng
		// thái cũ và ghi đè .cast bằng tệp chỉ có header.
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "EXAM")
		r.Output(id, []byte("noi-dung-can-giu"))
		endSession(t, st, id, clk.now())
		paused, resume := make(chan struct{}), make(chan struct{})
		var first atomic.Bool
		r.beforeClaim = func() {
			if first.CompareAndSwap(false, true) {
				close(paused)
				<-resume
			}
		}
		done := make(chan error, 1)
		go func() { done <- r.Finish(ctx, id) }() // lượt A dừng sau lần đọc đầu
		<-paused
		if err := r.Finish(ctx, id); err != nil { // lượt B chạy trọn
			t.Fatal(err)
		}
		close(resume)
		if err := <-done; err != nil {
			t.Fatal(err)
		}
		if cast := string(objs.Bytes(castKey(id))); !strings.Contains(cast, "noi-dung-can-giu") {
			t.Errorf("bản ghi bị ghi đè: %q", cast)
		}
	})

	t.Run("FR-005 Finish lỗi được ghép lại ở lượt FinishPending kế tiếp", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "EXAM")
		r.Output(id, []byte("can-giu"))
		endSession(t, st, id, clk.now())
		objs.SetFail(true)
		if err := r.Finish(ctx, id); err == nil {
			t.Fatal("kho lỗi mà Finish không báo lỗi")
		}
		objs.SetFail(false)
		r.FinishPending(ctx)
		if cast := string(objs.Bytes(castKey(id))); !strings.Contains(cast, "can-giu") {
			t.Errorf("bản ghi sau khi ghép lại: %q", cast)
		}
	})

	t.Run("phiên không mở terminal không có bản ghi", func(t *testing.T) {
		st, objs, clk := open(t), NewMemory(), &clock{}
		r := newRecorder(t, st, objs, clk)
		id := newSession(t, st, "PRACTICE")
		endSession(t, st, id, clk.now())
		if err := r.Finish(ctx, id); err != nil {
			t.Fatal(err)
		}
		if _, _, err := r.Open(ctx, id); err != store.ErrNotFound {
			t.Errorf("mong đợi không có bản ghi: %v", err)
		}
	})
}

// FR-006, FR-007, SC-003: đường dẫn có chữ ký.
func TestSigner(t *testing.T) {
	s := Signer{Key: bytes.Repeat([]byte("k"), 32), BaseURL: "https://crucible.local/api/runtime/"}
	id := uuid.New()
	now := time.Unix(1797400000, 0)
	u, exp := s.URL(id, now)
	if !strings.HasPrefix(u, "https://crucible.local/api/runtime/v1/recordings/"+id.String()+"?") || !exp.Equal(now.Add(URLTTL)) {
		t.Fatalf("url %s, hết hạn %v", u, exp)
	}
	sig := s.mac(id, exp.Unix())
	if err := s.Verify(id, exp.Unix(), sig, now.Add(4*time.Minute)); err != nil {
		t.Errorf("chữ ký đúng bị từ chối: %v", err)
	}
	for name, err := range map[string]error{
		"hết hạn":      s.Verify(id, exp.Unix(), sig, now.Add(6*time.Minute)),
		"sửa thời hạn": s.Verify(id, exp.Unix()+3600, sig, now),
		"sửa mã phiên": s.Verify(uuid.New(), exp.Unix(), sig, now),
		"sửa chữ ký":   s.Verify(id, exp.Unix(), strings.Repeat("0", 64), now),
		"khóa khác ký": Signer{Key: bytes.Repeat([]byte("x"), 32)}.Verify(id, exp.Unix(), sig, now),
	} {
		if err == nil {
			t.Errorf("%s: được chấp nhận", name)
		}
	}
}
