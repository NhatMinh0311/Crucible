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
	// AutoCreated: tài khoản do runtime-api tự tạo (spec 006 FR-009), chưa được ghi qua putQuotaAccount.
	AutoCreated bool
	CreatedAt   time.Time
	UpdatedAt   time.Time
}

// QuotaDefaults là giá trị quota.default* dùng khi tạo tài khoản gốc mới (BR-M1.21).
type QuotaDefaults struct {
	WeeklyMinutes, MaxConcurrentSessions, MonthlyReservationSlotHours int
}

const quotaColumns = `ref, parent_ref, weekly_minutes, max_concurrent_sessions, monthly_reservation_slot_hours,
	auto_created, created_at, updated_at`

func scanQuota(row pgx.Row) (*QuotaAccount, error) {
	var a QuotaAccount
	err := row.Scan(&a.Ref, &a.ParentRef, &a.WeeklyMinutes, &a.MaxConcurrentSessions, &a.MonthlyReservationSlotHours,
		&a.AutoCreated, &a.CreatedAt, &a.UpdatedAt)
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
		monthly_reservation_slot_hours, auto_created) VALUES ($1, $2, $3, $4, true) ON CONFLICT (ref) DO NOTHING`,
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

// HeldMinutes trả tổng số phút tối đa (thời hạn cộng gia hạn) của các phiên PRACTICE chưa kết thúc của tài khoản: phần
// giữ chỗ trong trần giờ máy cho tới khi phiên kết thúc và được ghi sổ theo số phút thực tế (#113).
func HeldMinutes(ctx context.Context, q Querier, ref string) (int, error) {
	var n int
	err := q.QueryRow(ctx, `SELECT COALESCE(sum(ttl_minutes + extension_minutes), 0) FROM sessions
		WHERE quota_account_ref = $1 AND priority = 'PRACTICE' AND phase IN ('PENDING', 'PROVISIONING', 'READY', 'EXPIRING')`,
		ref).Scan(&n)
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

// QuotaFilter lọc danh sách tài khoản hạn mức.
type QuotaFilter struct {
	ParentRef *string
	RootOnly  bool
}

// ListQuotaAccounts trả tài khoản theo bộ lọc, sắp theo ref.
func ListQuotaAccounts(ctx context.Context, q Querier, f QuotaFilter) ([]*QuotaAccount, error) {
	rows, err := q.Query(ctx, `SELECT `+quotaColumns+` FROM quota_accounts
		WHERE ($1::text IS NULL OR parent_ref = $1) AND (NOT $2 OR parent_ref IS NULL) ORDER BY ref LIMIT 1000`,
		f.ParentRef, f.RootOnly)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []*QuotaAccount
	for rows.Next() {
		a, err := scanQuota(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

// ChildrenSummary trả số tài khoản con và tổng weekly_minutes của chúng, không tính tài khoản except.
func ChildrenSummary(ctx context.Context, q Querier, parent, except string) (count, weekly int, err error) {
	err = q.QueryRow(ctx, `SELECT count(*), COALESCE(sum(weekly_minutes), 0) FROM quota_accounts
		WHERE parent_ref = $1 AND ref <> $2`, parent, except).Scan(&count, &weekly)
	return
}

// UpsertQuotaAccount tạo hoặc cập nhật tài khoản; MonthlyReservationSlotHours nil với tài khoản gốc thì giữ giá trị cũ.
func UpsertQuotaAccount(ctx context.Context, q Querier, a *QuotaAccount) error {
	_, err := q.Exec(ctx, `INSERT INTO quota_accounts (ref, parent_ref, weekly_minutes, max_concurrent_sessions,
		monthly_reservation_slot_hours) VALUES ($1, $2, $3, $4, $5)
		ON CONFLICT (ref) DO UPDATE SET parent_ref = EXCLUDED.parent_ref, weekly_minutes = EXCLUDED.weekly_minutes,
			max_concurrent_sessions = EXCLUDED.max_concurrent_sessions,
			monthly_reservation_slot_hours = CASE WHEN EXCLUDED.parent_ref IS NOT NULL THEN NULL
				ELSE COALESCE(EXCLUDED.monthly_reservation_slot_hours, quota_accounts.monthly_reservation_slot_hours) END,
			auto_created = false, updated_at = now()`,
		a.Ref, a.ParentRef, a.WeeklyMinutes, a.MaxConcurrentSessions, a.MonthlyReservationSlotHours)
	return err
}

// UsedSlotHours trả tổng chỗ × giờ đã tính vào tháng month của tài khoản gốc; đặt trước hủy trước giờ bắt đầu được
// hoàn lại (BR-M1.20).
func UsedSlotHours(ctx context.Context, q Querier, rootRef string, month time.Time) (float64, error) {
	var n float64
	err := q.QueryRow(ctx, `SELECT COALESCE(sum(slot_hours), 0)::float8 FROM reservations
		WHERE root_ref = $1 AND budget_month = $2::date AND (cancelled_at IS NULL OR cancelled_at >= starts_at)`,
		rootRef, month.Format(time.DateOnly)).Scan(&n)
	return n, err
}
