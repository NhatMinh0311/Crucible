package capacity_test

import (
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
)

func vn(s string) time.Time {
	t, err := time.ParseInLocation("2006-01-02 15:04:05", s, capacity.VN)
	if err != nil {
		panic(err)
	}
	return t
}

// BR-M1.3: tuần bắt đầu 00:00 thứ Hai giờ Việt Nam.
func TestWeekStart(t *testing.T) {
	cases := map[string]string{
		"2026-12-14 00:30:00": "2026-12-14", // thứ Hai
		"2026-12-13 23:59:59": "2026-12-07", // Chủ nhật, còn thuộc tuần trước
		"2026-12-20 12:00:00": "2026-12-14",
	}
	for in, want := range cases {
		got := capacity.WeekStart(vn(in).UTC())
		if got.Format("2006-01-02") != want || got.Hour() != 0 || got.Location() != capacity.VN {
			t.Errorf("WeekStart(%s) = %v, mong đợi %s 00:00 giờ Việt Nam", in, got, want)
		}
	}
}

// BR-M1.20: ngân sách tính theo tháng dương lịch giờ Việt Nam.
func TestMonthStart(t *testing.T) {
	if got := capacity.MonthStart(vn("2026-12-01 00:30:00").UTC()); got.Format("2006-01-02") != "2026-12-01" {
		t.Errorf("đầu tháng = %v", got)
	}
	if got := capacity.MonthStart(vn("2026-11-30 23:59:00").UTC()); got.Format("2006-01-02") != "2026-11-01" {
		t.Errorf("cuối tháng 11 = %v", got)
	}
}

// BR-M1.3, AC-R2.5: số phút làm tròn lên.
func TestUsedMinutes(t *testing.T) {
	ready := vn("2026-12-14 10:00:00")
	cases := []struct {
		ended time.Time
		want  int
	}{
		{ready.Add(20*time.Minute + time.Second), 21},
		{ready.Add(20 * time.Minute), 20},
		{ready, 0},
		{ready.Add(-time.Minute), 0},
	}
	for _, c := range cases {
		if got := capacity.UsedMinutes(ready, c.ended); got != c.want {
			t.Errorf("UsedMinutes(%v) = %d, mong đợi %d", c.ended.Sub(ready), got, c.want)
		}
	}
}

// BR-M1.20: chỗ × giờ làm tròn lên theo nửa giờ.
func TestSlotHours(t *testing.T) {
	start := vn("2026-12-14 09:00:00")
	cases := []struct {
		slots int
		dur   time.Duration
		want  float64
	}{
		{30, time.Hour, 30},
		{10, 70 * time.Minute, 15},
		{1, time.Minute, 0.5},
		{4, 90 * time.Minute, 6},
	}
	for _, c := range cases {
		if got := capacity.SlotHours(c.slots, start, start.Add(c.dur)); got != c.want {
			t.Errorf("SlotHours(%d, %v) = %v, mong đợi %v", c.slots, c.dur, got, c.want)
		}
	}
}

// CR-MOD-M1 mục 5.1: chi phí phiên và chi phí chỗ đặt trước (spec 006 FR-001).
func TestCosts(t *testing.T) {
	profiles := map[string]int64{"small": 256 << 20, "medium": 512 << 20}
	withMirror := capacity.Costs{Profiles: profiles, Overhead: 64 << 20, Mirror: true}
	if got := withMirror.Session("small", "none"); got != 320<<20 {
		t.Errorf("small none = %d MiB", got>>20)
	}
	if got := withMirror.Session("small", "mirror"); got != (320+96)<<20 {
		t.Errorf("small mirror = %d MiB, mong đợi 416", got>>20)
	}
	if got := withMirror.Slot("medium"); got != (576+96)<<20 {
		t.Errorf("chỗ medium = %d MiB, mong đợi 672", got>>20)
	}
	noMirror := capacity.Costs{Profiles: profiles, Overhead: 64 << 20}
	if got := noMirror.Session("small", "mirror"); got != 320<<20 {
		t.Errorf("không có máy chủ gói thì không có bộ chuyển tiếp: %d MiB", got>>20)
	}
	if got := noMirror.Slot("small"); got != 320<<20 {
		t.Errorf("chỗ small không có máy chủ gói = %d MiB", got>>20)
	}
}
