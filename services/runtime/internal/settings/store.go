package settings

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// Setting là một tham số với giá trị hiện hành; UpdatedAt, UpdatedBy chỉ có khi tham số đã được sửa.
type Setting struct {
	Def
	Value     float64
	UpdatedAt *time.Time
	UpdatedBy *uuid.UUID
}

// Change là một lần sửa tham số.
type Change struct {
	Key       string
	OldValue  float64
	NewValue  float64
	ChangedAt time.Time
	ChangedBy uuid.UUID
}

// Store là nguồn tham số đọc bảng settings qua bộ nhớ đệm (BR-M1.27). Get không bao giờ chờ CSDL: trả ngay giá trị đang
// giữ và, khi giá trị cũ hơn TTL (30 giây), làm mới ở nền. Get được gọi cả trong transaction đang giữ kết nối (vòng xếp
// hàng, kiểm hạn mức), nên chờ CSDL ở đây có thể kẹt khi pool cạn. CSDL lỗi thì giữ giá trị đã đọc gần nhất; Update ghi
// thẳng giá trị mới vào bộ nhớ đệm nên bản dịch vụ nhận sửa dùng giá trị mới ngay, kể cả khi lần đọc sau lỗi (review
// PR #91).
type Store struct {
	Pool *pgxpool.Pool
	Log  *slog.Logger
	TTL  time.Duration
	Now  func() time.Time

	mu         sync.Mutex
	set        map[string]float64 // giá trị đã sửa đọc được gần nhất
	loaded     time.Time          // lần đọc gần nhất (kể cả lỗi); 0: chưa đọc
	refreshing bool
	closed     bool // Wait đã gọi: không tạo lượt làm mới mới (wg.Go song song với wg.Wait gây panic)
	// gen tăng mỗi lần apply; lượt làm mới bắt đầu trước một lần sửa thì bỏ kết quả, để giá trị cũ đọc từ trước khi sửa
	// commit không ghi đè giá trị mới.
	gen uint64
	wg  sync.WaitGroup
	// afterLoad chạy giữa lúc đọc xong CSDL và lúc ghi bộ nhớ đệm; chỉ kiểm thử đặt.
	afterLoad func()
}

func (s *Store) now() time.Time {
	if s.Now != nil {
		return s.Now()
	}
	return time.Now().UTC()
}

func (s *Store) ttl() time.Duration {
	if s.TTL > 0 {
		return s.TTL
	}
	return 30 * time.Second
}

// Load đọc CSDL ngay; gọi lúc khởi động để thao tác đầu tiên đã dùng giá trị đã sửa.
func (s *Store) Load(ctx context.Context) error {
	s.mu.Lock()
	gen := s.gen
	s.mu.Unlock()
	set, err := s.load(ctx)
	s.mu.Lock()
	defer s.mu.Unlock()
	s.loaded = s.now()
	if err != nil {
		return err
	}
	if s.gen == gen {
		s.set = set
	}
	return nil
}

// Get trả tham số hiện hành.
func (s *Store) Get(context.Context) Values {
	s.mu.Lock()
	defer s.mu.Unlock()
	if (s.loaded.IsZero() || s.now().Sub(s.loaded) >= s.ttl()) && !s.refreshing && !s.closed {
		s.refreshing = true
		gen := s.gen
		s.wg.Go(func() { s.refresh(gen) })
	}
	return valuesFrom(s.set)
}

func (s *Store) refresh(gen uint64) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	set, err := s.load(ctx)
	if s.afterLoad != nil {
		s.afterLoad()
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.refreshing = false
	s.loaded = s.now() // lỗi cũng tính là một lần đọc: không gọi CSDL liên tục khi CSDL đang lỗi
	if err != nil {
		if s.Log != nil {
			s.Log.Warn("đọc tham số hệ thống, dùng giá trị đã đọc gần nhất", "err", err)
		}
		return
	}
	if s.gen != gen {
		return // có lần sửa trong lúc đọc: giữ giá trị apply đã ghi, lần làm mới sau sẽ đọc lại
	}
	s.set = set
}

// Wait chờ lượt làm mới ở nền đang chạy (kiểm thử).
func (s *Store) Wait() { s.wg.Wait() }

// Close không tạo lượt làm mới mới nữa rồi chờ lượt đang chạy; gọi khi dừng dịch vụ, trước khi đóng pool. Get vẫn trả
// giá trị đang giữ.
func (s *Store) Close() {
	s.mu.Lock()
	s.closed = true
	s.mu.Unlock()
	s.wg.Wait()
}

// apply ghi giá trị vừa sửa vào bộ nhớ đệm.
func (s *Store) apply(key string, v float64) {
	s.mu.Lock()
	defer s.mu.Unlock()
	next := make(map[string]float64, len(s.set)+1)
	for k, x := range s.set {
		next[k] = x
	}
	next[key] = v
	s.set = next
	s.gen++
}

func (s *Store) load(ctx context.Context) (map[string]float64, error) {
	rows, err := s.Pool.Query(ctx, `SELECT key, value::float8 FROM settings`)
	if err != nil {
		return nil, fmt.Errorf("đọc settings: %w", err)
	}
	defer rows.Close()
	set := map[string]float64{}
	for rows.Next() {
		var key string
		var v float64
		if err := rows.Scan(&key, &v); err != nil {
			return nil, fmt.Errorf("đọc settings: %w", err)
		}
		if _, ok := Lookup(key); ok { // bỏ qua khóa không còn trong bảng định nghĩa
			set[key] = v
		}
	}
	return set, rows.Err()
}

// List trả mọi tham số theo thứ tự của bảng định nghĩa, đọc thẳng CSDL.
func (s *Store) List(ctx context.Context) ([]Setting, error) {
	rows, err := s.Pool.Query(ctx, `SELECT key, value::float8, updated_at, updated_by FROM settings`)
	if err != nil {
		return nil, fmt.Errorf("đọc settings: %w", err)
	}
	defer rows.Close()
	type row struct {
		v  float64
		at time.Time
		by uuid.UUID
	}
	got := map[string]row{}
	for rows.Next() {
		var key string
		var r row
		if err := rows.Scan(&key, &r.v, &r.at, &r.by); err != nil {
			return nil, fmt.Errorf("đọc settings: %w", err)
		}
		got[key] = r
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("đọc settings: %w", err)
	}
	out := make([]Setting, 0, len(Defs))
	for _, d := range Defs {
		st := Setting{Def: d, Value: d.Default}
		if r, ok := got[d.Key]; ok {
			at, by := r.at, r.by
			st.Value, st.UpdatedAt, st.UpdatedBy = r.v, &at, &by
		}
		out = append(out, st)
	}
	return out, nil
}

// Update sửa tham số (spec 012 FR-002). Khóa lạ trả ErrUnknownKey; giá trị không hợp lệ trả *RangeError. Giá trị bằng
// giá trị hiện hành thì không ghi gì. Khóa advisory theo khóa tham số tuần tự hóa các lần sửa đồng thời, kể cả khi tham
// số chưa có dòng nào, để lần sau ghi đè và old_value của nó là giá trị lần trước vừa ghi.
func (s *Store) Update(ctx context.Context, key string, value float64, by uuid.UUID) (Setting, error) {
	def, ok := Lookup(key)
	if !ok {
		return Setting{}, ErrUnknownKey
	}
	if err := def.Check(value); err != nil {
		return Setting{}, err
	}
	out := Setting{Def: def}
	err := pgx.BeginFunc(ctx, s.Pool, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtextextended('settings:' || $1, 0))`, key); err != nil {
			return fmt.Errorf("khóa tham số: %w", err)
		}
		var cur float64
		var at time.Time
		var who uuid.UUID
		err := tx.QueryRow(ctx, `SELECT value::float8, updated_at, updated_by FROM settings WHERE key = $1`, key).Scan(&cur, &at, &who)
		switch {
		case errors.Is(err, pgx.ErrNoRows):
			cur = def.Default
		case err != nil:
			return fmt.Errorf("đọc tham số: %w", err)
		default:
			out.UpdatedAt, out.UpdatedBy = &at, &who
		}
		out.Value = cur
		if cur == value {
			return nil // spec 012 điểm làm rõ 4: trùng giá trị không ghi lịch sử
		}
		now := s.now()
		if _, err := tx.Exec(ctx, `INSERT INTO settings (key, value, updated_at, updated_by) VALUES ($1, $2, $3, $4)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = EXCLUDED.updated_at,
			updated_by = EXCLUDED.updated_by`, key, value, now, by); err != nil {
			return fmt.Errorf("ghi tham số: %w", err)
		}
		if _, err := tx.Exec(ctx, `INSERT INTO settings_history (key, old_value, new_value, changed_at, changed_by)
			VALUES ($1, $2, $3, $4, $5)`, key, cur, value, now, by); err != nil {
			return fmt.Errorf("ghi lịch sử tham số: %w", err)
		}
		out.Value, out.UpdatedAt, out.UpdatedBy = value, &now, &by
		return nil
	})
	if err != nil {
		return Setting{}, err
	}
	s.apply(key, out.Value)
	return out, nil
}

// History trả lịch sử sửa của một khóa, mới nhất trước (spec 012 FR-003).
func (s *Store) History(ctx context.Context, key string, page, size int) ([]Change, error) {
	if _, ok := Lookup(key); !ok {
		return nil, ErrUnknownKey
	}
	rows, err := s.Pool.Query(ctx, `SELECT old_value::float8, new_value::float8, changed_at, changed_by FROM settings_history
		WHERE key = $1 ORDER BY changed_at DESC, id DESC LIMIT $2 OFFSET $3`, key, size, page*size)
	if err != nil {
		return nil, fmt.Errorf("đọc lịch sử tham số: %w", err)
	}
	defer rows.Close()
	out := []Change{}
	for rows.Next() {
		c := Change{Key: key}
		if err := rows.Scan(&c.OldValue, &c.NewValue, &c.ChangedAt, &c.ChangedBy); err != nil {
			return nil, fmt.Errorf("đọc lịch sử tham số: %w", err)
		}
		out = append(out, c)
	}
	return out, rows.Err()
}
