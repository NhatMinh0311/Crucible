package capacity

import "time"

// SearchDays là số ngày tối đa tìm khung giờ (CR-MOD-M1 mục 5.1).
const SearchDays = 14

// WindowQuery là điều kiện tìm khung giờ còn chỗ.
type WindowQuery struct {
	From     time.Time
	Duration time.Duration
	Slots    int
	// DailyStart, DailyEnd tính từ 00:00 giờ Việt Nam.
	DailyStart, DailyEnd time.Duration
	Limit                int
	// Lead là reservation.leadMinutes: khung giữ chỗ bắt đầu trước giờ thi một khoảng này.
	Lead time.Duration
}

// Window là một khung giờ còn đủ chỗ.
type Window struct {
	StartsAt, EndsAt time.Time
	AvailableSlots   int
}

// Windows duyệt các mốc 30 phút từ q.From trong SearchDays ngày, bỏ khung ra ngoài DailyStart–DailyEnd, và trả tối đa
// q.Limit khung đầu tiên mà available(khung giữ chỗ) ≥ q.Slots (spec 006 FR-017).
func Windows(q WindowQuery, available func(holdFrom, holdTo time.Time) int) []Window {
	const step = 30 * time.Minute
	start := q.From.Truncate(step) // giờ Việt Nam lệch UTC 7 giờ, nên mốc 30 phút trùng nhau
	if start.Before(q.From) {
		start = start.Add(step)
	}
	end := q.From.Add(SearchDays * 24 * time.Hour)
	var out []Window
	for s := start; s.Before(end) && len(out) < q.Limit; s = s.Add(step) {
		e := s.Add(q.Duration)
		d := s.In(VN)
		midnight := time.Date(d.Year(), d.Month(), d.Day(), 0, 0, 0, 0, VN)
		if s.Sub(midnight) < q.DailyStart || e.Sub(midnight) > q.DailyEnd {
			continue
		}
		if n := available(s.Add(-q.Lead), e); n >= q.Slots {
			out = append(out, Window{StartsAt: s, EndsAt: e, AvailableSlots: n})
		}
	}
	return out
}
