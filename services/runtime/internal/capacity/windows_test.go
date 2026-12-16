package capacity_test

import (
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
)

func starts(ws []capacity.Window) []string {
	out := []string{}
	for _, w := range ws {
		out = append(out, w.StartsAt.In(capacity.VN).Format("01-02 15:04"))
	}
	return out
}

// AC-L2.1, spec 006 FR-017: gợi ý khung giờ gần nhất còn đủ chỗ.
func TestWindows(t *testing.T) {
	always := func(time.Time, time.Time) int { return 10 }
	base := capacity.WindowQuery{Duration: 90 * time.Minute, Slots: 5, DailyStart: 7 * time.Hour, DailyEnd: 21 * time.Hour,
		Limit: 3, Lead: 15 * time.Minute}

	t.Run("AC-L2.1 mốc 30 phút đầu tiên trong giờ hằng ngày", func(t *testing.T) {
		q := base
		q.From = vn("2026-12-14 06:10:00")
		if got := starts(capacity.Windows(q, always)); !equal(got, "12-14 07:00", "12-14 07:30", "12-14 08:00") {
			t.Fatalf("%v", got)
		}
	})
	t.Run("AC-L2.1 khung phải nằm trọn trong giờ hằng ngày", func(t *testing.T) {
		q := base
		q.From = vn("2026-12-14 19:10:00")
		if got := starts(capacity.Windows(q, always)); !equal(got, "12-14 19:30", "12-15 07:00", "12-15 07:30") {
			t.Fatalf("%v", got)
		}
	})
	t.Run("AC-L2.1 mốc bắt đầu trùng from được tính", func(t *testing.T) {
		q := base
		q.From, q.Limit = vn("2026-12-14 07:00:00"), 1
		if got := starts(capacity.Windows(q, always)); !equal(got, "12-14 07:00") {
			t.Fatalf("%v", got)
		}
	})
	t.Run("AC-L2.1 khung giữ chỗ gồm thời gian giữ trước giờ thi", func(t *testing.T) {
		slot := int64(320 << 20)
		existing := []capacity.Hold{{From: vn("2026-12-14 06:45:00"), To: vn("2026-12-14 12:00:00"), Bytes: 8 * slot}}
		q := base
		q.From, q.Duration, q.Slots, q.Limit = vn("2026-12-14 06:00:00"), time.Hour, 1, 1
		ws := capacity.Windows(q, func(from, to time.Time) int {
			return int(capacity.Reservable(10*slot, 0.8, existing, from, to) / slot)
		})
		if got := starts(ws); !equal(got, "12-14 12:30") || ws[0].AvailableSlots != 8 {
			t.Fatalf("%v %+v", got, ws)
		}
	})
	t.Run("AC-L2.1 không có khung trong 14 ngày thì rỗng", func(t *testing.T) {
		q := base
		q.From = vn("2026-12-14 06:00:00")
		calls := 0
		ws := capacity.Windows(q, func(from, to time.Time) int {
			calls++
			if to.After(vn("2026-12-28 06:00:00").Add(2 * time.Hour)) {
				t.Fatalf("tìm quá 14 ngày: %v", to)
			}
			return 0
		})
		if len(ws) != 0 || calls == 0 {
			t.Fatalf("%v sau %d lần", starts(ws), calls)
		}
	})
}

func equal(got []string, want ...string) bool {
	if len(got) != len(want) {
		return false
	}
	for i := range got {
		if got[i] != want[i] {
			return false
		}
	}
	return true
}
