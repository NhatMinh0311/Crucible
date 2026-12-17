// Package settings cung cấp tham số nghiệp vụ của M1 (CR-DOC-01 mục 5.6, BR-M1.27, spec 012): bảng định nghĩa với mặc
// định và khoảng hợp lệ, nguồn đọc CSDL qua bộ nhớ đệm, sửa và lịch sử sửa.
package settings

import (
	"context"
	"errors"
	"fmt"
	"math"
	"time"
)

// Values là tham số nghiệp vụ tại một thời điểm.
type Values struct {
	QueueTimeout                   time.Duration // queue.timeoutMinutes (BR-M1.8)
	ReservationMaxCapacityRatio    float64       // reservation.maxCapacityRatio (BR-M1.7)
	ReservationLead                time.Duration // reservation.leadMinutes (BR-M1.6)
	QuotaDefaultWeeklyMinutes      int           // quota.defaultWeeklyMinutes (BR-M1.21)
	QuotaDefaultMaxConcurrent      int           // quota.defaultMaxConcurrentSessions
	QuotaDefaultReservationSlotHrs int           // quota.defaultReservationSlotHours (BR-M1.20)
	CPUAbuseRatio                  float64       // cpuAbuse.ratio (BR-M1.22, #22)
	CPUAbuseWindow                 time.Duration // cpuAbuse.windowMinutes
	CPUAbuseGrace                  time.Duration // cpuAbuse.graceMinutes
	RecordingExamRetentionDays     int           // recording.examRetentionDays (spec 009 FR-010)
	RecordingRetentionDays         int           // recording.retentionDays (spec 009 FR-010)
}

// Source trả tham số hiện hành.
type Source interface {
	Get(ctx context.Context) Values
}

// Unit là đơn vị của tham số, theo enum `unit` của hợp đồng.
type Unit string

const (
	Minutes   Unit = "MINUTES"
	Days      Unit = "DAYS"
	Ratio     Unit = "RATIO"
	Count     Unit = "COUNT"
	SlotHours Unit = "SLOT_HOURS"
)

// Def là định nghĩa một tham số: mặc định, khoảng hợp lệ, đơn vị, mô tả (CR-DOC-01 mục 5.6).
type Def struct {
	Key         string
	Default     float64
	Min, Max    float64
	Unit        Unit
	Description string
}

// Integer cho biết tham số phải nguyên: mọi đơn vị trừ tỉ lệ (spec 012, điểm làm rõ 2).
func (d Def) Integer() bool { return d.Unit != Ratio }

// Defs là bảng định nghĩa, theo thứ tự của CR-DOC-01 mục 5.6.
var Defs = []Def{
	{"queue.timeoutMinutes", 10, 1, 60, Minutes, "Thời gian chờ cấp tối đa của phiên"},
	{"reservation.maxCapacityRatio", 0.8, 0.5, 0.95, Ratio, "Tỉ lệ sức chứa tối đa dành cho đặt trước"},
	{"reservation.leadMinutes", 15, 5, 60, Minutes, "Thời gian giữ chỗ trước giờ thi"},
	{"quota.defaultWeeklyMinutes", 6000, 0, 100000, Minutes, "Trần giờ máy mỗi tuần của giảng viên mới"},
	{"quota.defaultMaxConcurrentSessions", 60, 1, 500, Count, "Trần phiên đồng thời của giảng viên mới"},
	{"quota.defaultReservationSlotHours", 300, 0, 100000, SlotHours, "Ngân sách chỗ × giờ đặt trước mỗi tháng của giảng viên mới"},
	{"cpuAbuse.ratio", 0.9, 0.5, 1.0, Ratio, "Ngưỡng dùng CPU bất thường so với giới hạn CPU"},
	{"cpuAbuse.windowMinutes", 10, 5, 60, Minutes, "Cửa sổ tính trung bình để phát hiện dùng CPU bất thường"},
	{"cpuAbuse.graceMinutes", 5, 1, 30, Minutes, "Thời gian từ cảnh báo tới khi kết thúc phiên luyện tập"},
	{"recording.examRetentionDays", 60, 30, 365, Days, "Thời hạn giữ bản ghi phiên thi tính từ khi phiên kết thúc"},
	{"recording.retentionDays", 15, 1, 180, Days, "Thời hạn giữ bản ghi phiên luyện tập, bài tập"},
}

// Lookup tìm định nghĩa theo khóa.
func Lookup(key string) (Def, bool) {
	for _, d := range Defs {
		if d.Key == key {
			return d, true
		}
	}
	return Def{}, false
}

// ErrUnknownKey: khóa không có trong M1 (404).
var ErrUnknownKey = errors.New("khóa tham số không có trong M1")

// RangeError: giá trị ngoài khoảng hợp lệ hoặc không nguyên (422 SETTING_OUT_OF_RANGE).
type RangeError struct{ Detail string }

func (e *RangeError) Error() string { return e.Detail }

// Check kiểm giá trị mới của tham số.
func (d Def) Check(v float64) error {
	if math.IsNaN(v) || math.IsInf(v, 0) {
		return &RangeError{fmt.Sprintf("%s phải là số hữu hạn", d.Key)}
	}
	if v < d.Min || v > d.Max {
		return &RangeError{fmt.Sprintf("%s phải trong khoảng [%g, %g]", d.Key, d.Min, d.Max)}
	}
	if d.Integer() && v != math.Trunc(v) {
		return &RangeError{fmt.Sprintf("%s phải là số nguyên", d.Key)}
	}
	return nil
}

// valuesFrom dựng Values từ các giá trị đã sửa; khóa không có dùng mặc định.
func valuesFrom(set map[string]float64) Values {
	v := func(key string) float64 {
		if x, ok := set[key]; ok {
			return x
		}
		d, _ := Lookup(key)
		return d.Default
	}
	minutes := func(key string) time.Duration { return time.Duration(v(key)) * time.Minute }
	return Values{
		QueueTimeout:                   minutes("queue.timeoutMinutes"),
		ReservationMaxCapacityRatio:    v("reservation.maxCapacityRatio"),
		ReservationLead:                minutes("reservation.leadMinutes"),
		QuotaDefaultWeeklyMinutes:      int(v("quota.defaultWeeklyMinutes")),
		QuotaDefaultMaxConcurrent:      int(v("quota.defaultMaxConcurrentSessions")),
		QuotaDefaultReservationSlotHrs: int(v("quota.defaultReservationSlotHours")),
		CPUAbuseRatio:                  v("cpuAbuse.ratio"),
		CPUAbuseWindow:                 minutes("cpuAbuse.windowMinutes"),
		CPUAbuseGrace:                  minutes("cpuAbuse.graceMinutes"),
		RecordingExamRetentionDays:     int(v("recording.examRetentionDays")),
		RecordingRetentionDays:         int(v("recording.retentionDays")),
	}
}

// Defaults là nguồn chỉ có giá trị mặc định; dùng trong kiểm thử và khi không có CSDL.
type Defaults struct{}

// Get trả giá trị mặc định của CR-DOC-01 mục 5.6.
func (Defaults) Get(context.Context) Values { return valuesFrom(nil) }
