package capacity

import (
	"math"
	"time"
)

// VN là giờ Việt Nam (UTC+7, không có giờ mùa hè); dùng cố định để không phụ thuộc dữ liệu múi giờ của hệ thống.
var VN = time.FixedZone("ICT", 7*3600)

// WeekStart trả 00:00 thứ Hai giờ Việt Nam của tuần chứa t (BR-M1.3).
func WeekStart(t time.Time) time.Time {
	d := t.In(VN)
	offset := (int(d.Weekday()) + 6) % 7 // thứ Hai = 0
	return time.Date(d.Year(), d.Month(), d.Day()-offset, 0, 0, 0, 0, VN)
}

// MonthStart trả 00:00 ngày đầu tháng giờ Việt Nam của tháng chứa t (BR-M1.20).
func MonthStart(t time.Time) time.Time {
	d := t.In(VN)
	return time.Date(d.Year(), d.Month(), 1, 0, 0, 0, 0, VN)
}

// UsedMinutes trả số phút làm tròn lên từ ready tới ended, 0 nếu ended không sau ready (BR-M1.3).
func UsedMinutes(ready, ended time.Time) int {
	if !ended.After(ready) {
		return 0
	}
	return int(math.Ceil(ended.Sub(ready).Minutes()))
}

// SlotHours trả số chỗ × số giờ của khung, số giờ làm tròn lên theo nửa giờ (BR-M1.20).
func SlotHours(slots int, start, end time.Time) float64 {
	halfHours := math.Ceil(end.Sub(start).Minutes() / 30)
	return float64(slots) * halfHours / 2
}
