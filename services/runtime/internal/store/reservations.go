package store

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
)

// ErrReservationRefTaken: reservation_ref đã thuộc một đặt trước chưa hủy.
var ErrReservationRefTaken = errors.New("reservationRef đã có đặt trước chưa hủy")

// Reservation là một dòng của reservations (specs/006 plan mục 6).
type Reservation struct {
	ID              uuid.UUID
	Ref             string
	QuotaAccountRef string
	RootRef         string
	Profile         string
	Slots           int
	SlotCost        int64
	StartsAt        time.Time
	EndsAt          time.Time
	SlotHours       float64
	BudgetMonth     time.Time
	PrepullImages   []string
	Capabilities    []string
	CancelledAt     *time.Time
	ClosedAt        *time.Time
	CreatedAt       time.Time
	// LeadMinutes: reservation.leadMinutes chốt khi tạo (spec 012 mục 6).
	LeadMinutes int
}

// HoldStart trả thời điểm bắt đầu giữ chỗ: giờ bắt đầu trừ thời gian giữ chỗ đã chốt.
func (r *Reservation) HoldStart() time.Time {
	return r.StartsAt.Add(-time.Duration(r.LeadMinutes) * time.Minute)
}

// HoldEnd trả thời điểm thôi giữ chỗ: giờ kết thúc, hoặc lúc kỳ thi đóng nếu sớm hơn.
func (r *Reservation) HoldEnd() time.Time {
	if r.ClosedAt != nil && r.ClosedAt.Before(r.EndsAt) {
		return *r.ClosedAt
	}
	return r.EndsAt
}

const reservationColumns = `id, reservation_ref, quota_account_ref, root_ref, profile, slots, slot_cost_bytes, starts_at,
	ends_at, slot_hours::float8, budget_month, prepull_images, capabilities, cancelled_at, closed_at, created_at, lead_minutes`

func scanReservation(row pgx.Row) (*Reservation, error) {
	var r Reservation
	err := row.Scan(&r.ID, &r.Ref, &r.QuotaAccountRef, &r.RootRef, &r.Profile, &r.Slots, &r.SlotCost, &r.StartsAt,
		&r.EndsAt, &r.SlotHours, &r.BudgetMonth, &r.PrepullImages, &r.Capabilities, &r.CancelledAt, &r.ClosedAt, &r.CreatedAt, &r.LeadMinutes)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	return &r, err
}

// InsertReservation thêm đặt trước; trả ErrReservationRefTaken khi trùng reservation_ref chưa hủy.
func InsertReservation(ctx context.Context, q Querier, r *Reservation) error {
	_, err := q.Exec(ctx, `INSERT INTO reservations (id, reservation_ref, quota_account_ref, root_ref, profile, slots,
		slot_cost_bytes, starts_at, ends_at, slot_hours, budget_month, prepull_images, capabilities, lead_minutes)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11::date, $12, $13, $14)`,
		r.ID, r.Ref, r.QuotaAccountRef, r.RootRef, r.Profile, r.Slots, r.SlotCost, r.StartsAt, r.EndsAt, r.SlotHours,
		r.BudgetMonth.Format(time.DateOnly), r.PrepullImages, r.Capabilities, r.LeadMinutes)
	var pgErr *pgconn.PgError
	if errors.As(err, &pgErr) && pgErr.Code == "23505" && pgErr.ConstraintName == "reservations_ref_open" {
		return ErrReservationRefTaken
	}
	return err
}

// GetReservation đọc một đặt trước.
func GetReservation(ctx context.Context, q Querier, id uuid.UUID) (*Reservation, error) {
	return scanReservation(q.QueryRow(ctx, `SELECT `+reservationColumns+` FROM reservations WHERE id = $1`, id))
}

// LockReservation đọc và khóa dòng đặt trước tới hết transaction.
func LockReservation(ctx context.Context, tx pgx.Tx, id uuid.UUID) (*Reservation, error) {
	return scanReservation(tx.QueryRow(ctx, `SELECT `+reservationColumns+` FROM reservations WHERE id = $1 FOR UPDATE`, id))
}

// UpdateReservation ghi số chỗ, khung giờ và chỗ × giờ.
func UpdateReservation(ctx context.Context, q Querier, r *Reservation) error {
	_, err := q.Exec(ctx, `UPDATE reservations SET slots = $2, starts_at = $3, ends_at = $4, slot_hours = $5,
		budget_month = $6::date WHERE id = $1`, r.ID, r.Slots, r.StartsAt, r.EndsAt, r.SlotHours, r.BudgetMonth.Format(time.DateOnly))
	return err
}

// CancelReservation đánh dấu đã hủy nếu chưa hủy.
func CancelReservation(ctx context.Context, q Querier, id uuid.UUID, at time.Time) error {
	_, err := q.Exec(ctx, `UPDATE reservations SET cancelled_at = $2 WHERE id = $1 AND cancelled_at IS NULL`, id, at)
	return err
}

// CloseReservationByRef ghi thời điểm kỳ thi đóng cho đặt trước chưa hủy của ref; trả số dòng đã đổi.
func CloseReservationByRef(ctx context.Context, q Querier, ref string, at time.Time) (int64, error) {
	tag, err := q.Exec(ctx, `UPDATE reservations SET closed_at = $2 WHERE reservation_ref = $1 AND cancelled_at IS NULL
		AND closed_at IS NULL`, ref, at)
	return tag.RowsAffected(), err
}

// ListOpenReservations trả đặt trước chưa hủy có khung giờ kết thúc sau t.
func ListOpenReservations(ctx context.Context, q Querier, t time.Time) ([]*Reservation, error) {
	rows, err := q.Query(ctx, `SELECT `+reservationColumns+` FROM reservations
		WHERE cancelled_at IS NULL AND LEAST(ends_at, COALESCE(closed_at, ends_at)) > $1 ORDER BY starts_at`, t)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []*Reservation
	for rows.Next() {
		r, err := scanReservation(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// HasOpenReservations cho biết tài khoản gốc rootRef còn đặt trước chưa hủy, chưa kết thúc tại t.
func HasOpenReservations(ctx context.Context, q Querier, rootRef string, t time.Time) (bool, error) {
	var ok bool
	err := q.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM reservations WHERE root_ref = $1 AND cancelled_at IS NULL
		AND LEAST(ends_at, COALESCE(closed_at, ends_at)) > $2)`, rootRef, t).Scan(&ok)
	return ok, err
}

// SlotsInUse đếm phiên chưa kết thúc đang dùng chỗ của đặt trước ref.
func SlotsInUse(ctx context.Context, q Querier, ref string) (int, error) {
	var n int
	err := q.QueryRow(ctx, `SELECT count(*) FROM sessions WHERE reservation_ref = $1 AND reserved_slot
		AND phase IN ('PROVISIONING', 'READY', 'EXPIRING')`, ref).Scan(&n)
	return n, err
}

// UsedSlotHoursExcept như UsedSlotHours nhưng không tính đặt trước except.
func UsedSlotHoursExcept(ctx context.Context, q Querier, rootRef string, month time.Time, except uuid.UUID) (float64, error) {
	var n float64
	err := q.QueryRow(ctx, `SELECT COALESCE(sum(slot_hours), 0)::float8 FROM reservations
		WHERE root_ref = $1 AND budget_month = $2::date AND id <> $3 AND (cancelled_at IS NULL OR cancelled_at >= starts_at)`,
		rootRef, month.Format(time.DateOnly), except).Scan(&n)
	return n, err
}
