// Package settings cung cấp tham số nghiệp vụ của M1 (CR-DOC-01 mục 5.6). Bản hiện tại trả giá trị mặc định; #20 thay
// nguồn bằng bảng settings có bộ nhớ đệm (BR-M1.27) mà không đổi giao diện.
package settings

import (
	"context"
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
	RecordingExamRetentionDays     int           // recording.examRetentionDays (spec 009 FR-010)
	RecordingRetentionDays         int           // recording.retentionDays (spec 009 FR-010)
}

// Source trả tham số hiện hành.
type Source interface {
	Get(ctx context.Context) Values
}

// Defaults là nguồn chỉ có giá trị mặc định.
type Defaults struct{}

// Get trả giá trị mặc định của CR-DOC-01 mục 5.6.
func (Defaults) Get(context.Context) Values {
	return Values{
		QueueTimeout:                   10 * time.Minute,
		ReservationMaxCapacityRatio:    0.8,
		ReservationLead:                15 * time.Minute,
		QuotaDefaultWeeklyMinutes:      6000,
		QuotaDefaultMaxConcurrent:      60,
		QuotaDefaultReservationSlotHrs: 300,
		RecordingExamRetentionDays:     60,
		RecordingRetentionDays:         15,
	}
}
