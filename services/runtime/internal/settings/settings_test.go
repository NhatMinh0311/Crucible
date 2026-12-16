package settings_test

import (
	"context"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/settings"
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
		RecordingExamRetentionDays:     60, // spec 009 FR-010
		RecordingRetentionDays:         15,
	}
	if v != want {
		t.Fatalf("mặc định = %+v; mong đợi %+v", v, want)
	}
}
