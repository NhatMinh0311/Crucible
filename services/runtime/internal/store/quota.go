package store

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

// QuotaAccount là một dòng của quota_accounts (CR-MOD-M1 mục 7).
type QuotaAccount struct {
	Ref                         string
	ParentRef                   *string
	WeeklyMinutes               int
	MaxConcurrentSessions       int
	MonthlyReservationSlotHours *int
	CreatedAt                   time.Time
	UpdatedAt                   time.Time
}

// QuotaDefaults là giá trị quota.default* dùng khi tạo tài khoản gốc mới (BR-M1.21).
type QuotaDefaults struct {
	WeeklyMinutes, MaxConcurrentSessions, MonthlyReservationSlotHours int
}

const quotaColumns = `ref, parent_ref, weekly_minutes, max_concurrent_sessions, monthly_reservation_slot_hours,
	created_at, updated_at`

func scanQuota(row pgx.Row) (*QuotaAccount, error) {
	var a QuotaAccount
	err := row.Scan(&a.Ref, &a.ParentRef, &a.WeeklyMinutes, &a.MaxConcurrentSessions, &a.MonthlyReservationSlotHours,
		&a.CreatedAt, &a.UpdatedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	return &a, err
}

// GetQuotaAccount đọc một tài khoản hạn mức.
func GetQuotaAccount(ctx context.Context, q Querier, ref string) (*QuotaAccount, error) {
	return scanQuota(q.QueryRow(ctx, `SELECT `+quotaColumns+` FROM quota_accounts WHERE ref = $1`, ref))
}

// LockQuotaAccount đọc và khóa dòng tài khoản tới hết transaction.
func LockQuotaAccount(ctx context.Context, tx pgx.Tx, ref string) (*QuotaAccount, error) {
	return scanQuota(tx.QueryRow(ctx, `SELECT `+quotaColumns+` FROM quota_accounts WHERE ref = $1 FOR UPDATE`, ref))
}

// EnsureQuotaAccount tạo tài khoản gốc với giá trị mặc định nếu chưa có (spec 006 FR-009).
func EnsureQuotaAccount(ctx context.Context, q Querier, ref string, d QuotaDefaults) error {
	_, err := q.Exec(ctx, `INSERT INTO quota_accounts (ref, weekly_minutes, max_concurrent_sessions,
		monthly_reservation_slot_hours) VALUES ($1, $2, $3, $4) ON CONFLICT (ref) DO NOTHING`,
		ref, d.WeeklyMinutes, d.MaxConcurrentSessions, d.MonthlyReservationSlotHours)
	return err
}

// RootRef trả tài khoản gốc: tài khoản cha nếu có, nếu không là chính nó.
func (a *QuotaAccount) RootRef() string {
	if a.ParentRef != nil {
		return *a.ParentRef
	}
	return a.Ref
}

// UsedMinutes trả tổng số phút trong sổ của tài khoản cho tuần bắt đầu weekStart.
func UsedMinutes(ctx context.Context, q Querier, ref string, weekStart time.Time) (int, error) {
	var n int
	err := q.QueryRow(ctx, `SELECT COALESCE(sum(minutes), 0) FROM usage_ledger WHERE quota_account_ref = $1
		AND week_start = $2::date`, ref, weekStart.Format(time.DateOnly)).Scan(&n)
	return n, err
}

// ActiveSessionsOf đếm phiên chưa kết thúc của tài khoản; withChildren thì gồm cả các tài khoản con.
func ActiveSessionsOf(ctx context.Context, q Querier, ref string, withChildren bool) (int, error) {
	var n int
	err := q.QueryRow(ctx, `SELECT count(*) FROM sessions
		WHERE phase IN ('PENDING', 'PROVISIONING', 'READY', 'EXPIRING')
		AND (quota_account_ref = $1 OR ($2 AND quota_account_ref IN (SELECT ref FROM quota_accounts WHERE parent_ref = $1)))`,
		ref, withChildren).Scan(&n)
	return n, err
}

// InsertLedger ghi số phút của một phiên vào sổ; mỗi phiên một dòng (BR-M1.3).
func InsertLedger(ctx context.Context, q Querier, ref string, sessionID uuid.UUID, weekStart time.Time, minutes int, priority string) error {
	_, err := q.Exec(ctx, `INSERT INTO usage_ledger (quota_account_ref, session_id, week_start, minutes, priority)
		VALUES ($1, $2, $3::date, $4, $5) ON CONFLICT (session_id) DO NOTHING`,
		ref, sessionID, weekStart.Format(time.DateOnly), minutes, priority)
	return err
}
