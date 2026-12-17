package settings_test

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/settings"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Giá trị mặc định khớp CR-DOC-01 mục 5.6 (AC-R2.2, AC-R2.3, AC-R2.7, AC-R2.8, AC-L2.1).
func TestDefaults(t *testing.T) {
	v := settings.Defaults{}.Get(context.Background())
	want := settings.Values{
		QueueTimeout:                   10 * time.Minute,
		ReservationMaxCapacityRatio:    0.8,
		ReservationLead:                15 * time.Minute,
		QuotaDefaultWeeklyMinutes:      6000,
		QuotaDefaultMaxConcurrent:      60,
		QuotaDefaultReservationSlotHrs: 300,
		CPUAbuseRatio:                  0.9,
		CPUAbuseWindow:                 10 * time.Minute,
		CPUAbuseGrace:                  5 * time.Minute,
		RecordingExamRetentionDays:     60, // spec 009 FR-010
		RecordingRetentionDays:         15,
	}
	if v != want {
		t.Fatalf("mặc định = %+v; mong đợi %+v", v, want)
	}
	if len(settings.Defs) != 11 {
		t.Errorf("có %d khóa, hợp đồng SettingKey có 11", len(settings.Defs))
	}
}

// AC-P1.2, spec 012 điểm làm rõ 2: ngoài khoảng hoặc không nguyên với đơn vị khác tỉ lệ thì bị từ chối.
func TestCheck(t *testing.T) {
	for _, c := range []struct {
		key string
		v   float64
		ok  bool
	}{
		{"queue.timeoutMinutes", 1, true}, {"queue.timeoutMinutes", 60, true}, {"queue.timeoutMinutes", 0, false},
		{"queue.timeoutMinutes", 61, false}, {"queue.timeoutMinutes", 2.5, false},
		{"reservation.maxCapacityRatio", 0.75, true}, {"reservation.maxCapacityRatio", 0.96, false},
		{"quota.defaultMaxConcurrentSessions", 12.0, true}, {"recording.examRetentionDays", 29, false},
	} {
		d, _ := settings.Lookup(c.key)
		err := d.Check(c.v)
		var re *settings.RangeError
		if (err == nil) != c.ok || (err != nil && !errors.As(err, &re)) {
			t.Errorf("Check(%s, %v) = %v, mong đợi hợp lệ: %v", c.key, c.v, err, c.ok)
		}
	}
}

func TestStore(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()
	open := func(t *testing.T) (*settings.Store, *store.Store, *time.Time) {
		st, err := store.Open(ctx, testenv.FreshDatabase(t, pg))
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(st.Close)
		now := time.Date(2026, 12, 17, 3, 0, 0, 0, time.UTC)
		s := &settings.Store{Pool: st.Pool, Now: func() time.Time { return now }}
		t.Cleanup(s.Wait) // chạy trước st.Close
		return s, st, &now
	}
	admin := uuid.New()

	t.Run("BR-M1.27 AC-P1.3 sửa ghi lịch sử, giá trị mới có hiệu lực ngay ở bản nhận sửa", func(t *testing.T) {
		s, _, _ := open(t)
		if got := s.Get(ctx).QueueTimeout; got != 10*time.Minute {
			t.Fatalf("mặc định %v", got)
		}
		out, err := s.Update(ctx, "queue.timeoutMinutes", 20, admin)
		if err != nil || out.Value != 20 || out.UpdatedBy == nil || *out.UpdatedBy != admin {
			t.Fatalf("Update: %+v %v", out, err)
		}
		if got := s.Get(ctx).QueueTimeout; got != 20*time.Minute {
			t.Errorf("sau khi sửa Get = %v", got)
		}
		h, err := s.History(ctx, "queue.timeoutMinutes", 0, 20)
		if err != nil || len(h) != 1 || h[0].OldValue != 10 || h[0].NewValue != 20 || h[0].ChangedBy != admin {
			t.Errorf("lịch sử: %+v %v", h, err)
		}
		list, _ := s.List(ctx)
		for _, st := range list {
			if st.Key == "queue.timeoutMinutes" && (st.Value != 20 || st.UpdatedAt == nil) {
				t.Errorf("List: %+v", st)
			}
			if st.Key == "reservation.leadMinutes" && (st.Value != 15 || st.UpdatedAt != nil) {
				t.Errorf("tham số chưa sửa: %+v", st)
			}
		}
	})

	t.Run("spec 012 sửa trùng giá trị không ghi lịch sử; khóa lạ, giá trị sai bị từ chối", func(t *testing.T) {
		s, _, _ := open(t)
		if _, err := s.Update(ctx, "queue.timeoutMinutes", 10, admin); err != nil {
			t.Fatal(err)
		}
		if h, _ := s.History(ctx, "queue.timeoutMinutes", 0, 20); len(h) != 0 {
			t.Errorf("trùng mặc định vẫn ghi lịch sử: %+v", h)
		}
		if _, err := s.Update(ctx, "khong.co", 1, admin); !errors.Is(err, settings.ErrUnknownKey) {
			t.Errorf("khóa lạ: %v", err)
		}
		var re *settings.RangeError
		if _, err := s.Update(ctx, "queue.timeoutMinutes", 2.5, admin); !errors.As(err, &re) {
			t.Errorf("không nguyên: %v", err)
		}
	})

	t.Run("spec 012 sửa đồng thời: lần sau ghi đè, lịch sử ghi đủ và nối tiếp", func(t *testing.T) {
		s, _, _ := open(t)
		var wg sync.WaitGroup
		for _, v := range []float64{11, 12, 13, 14, 15, 16, 17, 18} {
			wg.Go(func() {
				if _, err := s.Update(ctx, "queue.timeoutMinutes", v, admin); err != nil {
					t.Error(err)
				}
			})
		}
		wg.Wait()
		h, _ := s.History(ctx, "queue.timeoutMinutes", 0, 100)
		if len(h) != 8 {
			t.Fatalf("có %d dòng lịch sử, mong đợi 8", len(h))
		}
		// Thời điểm giả giống nhau nên thứ tự theo id; mỗi lần sửa có old_value là new_value của lần trước.
		for i := 0; i+1 < len(h); i++ {
			if h[i].OldValue != h[i+1].NewValue {
				t.Errorf("lịch sử không nối tiếp: %+v", h)
				break
			}
		}
		if h[len(h)-1].OldValue != 10 {
			t.Errorf("lần đầu phải từ mặc định 10: %+v", h[len(h)-1])
		}
		list, _ := s.List(ctx)
		if list[0].Value != h[0].NewValue {
			t.Errorf("giá trị hiện hành %v khác lần sửa cuối %v", list[0].Value, h[0].NewValue)
		}
	})

	t.Run("BR-M1.27 bộ nhớ đệm: bản khác đọc lại ở nền sau 30 giây; CSDL lỗi giữ giá trị cũ", func(t *testing.T) {
		s, st, now := open(t)
		other := &settings.Store{Pool: st.Pool, Now: func() time.Time { return *now }}
		t.Cleanup(other.Wait)
		if err := other.Load(ctx); err != nil {
			t.Fatal(err)
		}
		if got := other.Get(ctx).ReservationLead; got != 15*time.Minute {
			t.Fatal(got)
		}
		if _, err := s.Update(ctx, "reservation.leadMinutes", 30, admin); err != nil {
			t.Fatal(err)
		}
		*now = now.Add(29 * time.Second)
		other.Get(ctx)
		other.Wait()
		if got := other.Get(ctx).ReservationLead; got != 15*time.Minute {
			t.Errorf("trước 30 giây đã đọc lại: %v", got)
		}
		*now = now.Add(2 * time.Second)
		if got := other.Get(ctx).ReservationLead; got != 15*time.Minute {
			t.Errorf("Get không chờ CSDL, lần gọi đầu khi đã cũ vẫn trả giá trị đang giữ: %v", got)
		}
		other.Wait()
		if got := other.Get(ctx).ReservationLead; got != 30*time.Minute {
			t.Errorf("làm mới ở nền chưa đọc giá trị mới: %v", got)
		}
		st.Pool.Close()
		*now = now.Add(time.Minute)
		other.Get(ctx)
		other.Wait()
		if got := other.Get(ctx).ReservationLead; got != 30*time.Minute {
			t.Errorf("CSDL lỗi mà mất giá trị đã đọc: %v", got)
		}
	})

	t.Run("BR-M1.27 review PR #91: CSDL lỗi ngay sau khi sửa, bản nhận sửa vẫn dùng giá trị mới", func(t *testing.T) {
		s, st, now := open(t)
		if err := s.Load(ctx); err != nil {
			t.Fatal(err)
		}
		if _, err := s.Update(ctx, "queue.timeoutMinutes", 30, admin); err != nil {
			t.Fatal(err)
		}
		st.Pool.Close()
		for range 2 {
			*now = now.Add(31 * time.Second)
			if got := s.Get(ctx).QueueTimeout; got != 30*time.Minute {
				t.Fatalf("quay về %v sau khi CSDL lỗi, mong đợi 30m", got)
			}
			s.Wait()
		}
	})

	t.Run("AC-P1.3 lịch sử mới nhất trước, phân trang", func(t *testing.T) {
		s, _, now := open(t)
		for i, v := range []float64{20, 30, 40} {
			*now = now.Add(time.Duration(i+1) * time.Minute)
			if _, err := s.Update(ctx, "recording.retentionDays", v, admin); err != nil {
				t.Fatal(err)
			}
		}
		p0, _ := s.History(ctx, "recording.retentionDays", 0, 2)
		p1, _ := s.History(ctx, "recording.retentionDays", 1, 2)
		if len(p0) != 2 || p0[0].NewValue != 40 || p0[1].NewValue != 30 || len(p1) != 1 || p1[0].NewValue != 20 {
			t.Errorf("trang 0 %+v, trang 1 %+v", p0, p1)
		}
	})
}
