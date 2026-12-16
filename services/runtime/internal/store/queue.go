package store

import (
	"context"
	"time"

	"github.com/jackc/pgx/v5"
)

// capacityLock là khóa advisory dùng chung của vòng xếp hàng và ghi đặt trước (specs/006 plan mục 5.3).
const capacityLock = 0x6372_7563_6170 // "crucap"

// LockCapacity tuần tự hóa kiểm tra sức chứa tới hết transaction.
func LockCapacity(ctx context.Context, tx pgx.Tx) error {
	_, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock($1)`, int64(capacityLock))
	return err
}

func listSessions(ctx context.Context, q Querier, where string, args ...any) ([]*Session, error) {
	return querySessions(ctx, q, `SELECT `+sessionColumns+` FROM sessions WHERE `+where+` ORDER BY created_at, id`, args...)
}

func querySessions(ctx context.Context, q Querier, query string, args ...any) ([]*Session, error) {
	rows, err := q.Query(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []*Session
	for rows.Next() {
		s, err := scanSession(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, s)
	}
	return out, rows.Err()
}

// ListPending trả các phiên đang chờ cấp.
func ListPending(ctx context.Context, q Querier) ([]*Session, error) {
	return listSessions(ctx, q, `phase = 'PENDING'`)
}

// LockPending trả các phiên đang chờ cấp và khóa dòng tới hết transaction, theo cùng thứ tự với ListPending. Phiên vừa
// được transaction khác kết thúc (Terminate giữ khóa dòng) bị loại sau khi transaction đó commit, nên vòng xếp hàng
// không ghi đè pha đã kết thúc bằng bản đọc cũ.
func LockPending(ctx context.Context, tx pgx.Tx) ([]*Session, error) {
	return querySessions(ctx, tx, `SELECT `+sessionColumns+` FROM sessions WHERE phase = 'PENDING'
		ORDER BY created_at, id FOR UPDATE`)
}

// ListAdmitted trả các phiên đã được cấp và chưa kết thúc (PROVISIONING, READY, EXPIRING).
func ListAdmitted(ctx context.Context, q Querier) ([]*Session, error) {
	return listSessions(ctx, q, `phase IN ('PROVISIONING', 'READY', 'EXPIRING')`)
}

// HoldingReservation là đặt trước chưa hủy và chưa hết khung giờ, dùng khi cấp phiên.
type HoldingReservation struct {
	Ref      string
	Profile  string
	Slots    int
	SlotCost int64
	StartsAt time.Time
	// EndsAt là giờ kết thúc, hoặc thời điểm kỳ thi đóng nếu sớm hơn.
	EndsAt time.Time
}

// ListHoldingReservations trả các đặt trước chưa hủy có khung giờ kết thúc sau now.
func ListHoldingReservations(ctx context.Context, q Querier, now time.Time) ([]HoldingReservation, error) {
	rows, err := q.Query(ctx, `SELECT reservation_ref, profile, slots, slot_cost_bytes, starts_at,
		LEAST(ends_at, COALESCE(closed_at, ends_at)) AS hold_end
		FROM reservations WHERE cancelled_at IS NULL AND LEAST(ends_at, COALESCE(closed_at, ends_at)) > $1`, now)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(r pgx.CollectableRow) (HoldingReservation, error) {
		var h HoldingReservation
		err := r.Scan(&h.Ref, &h.Profile, &h.Slots, &h.SlotCost, &h.StartsAt, &h.EndsAt)
		return h, err
	})
}
