package store

import (
	"context"
	"fmt"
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

// ListLost trả các phiên LOST chờ dọn khi máy phiên kết nối lại (BR-M1.11).
func ListLost(ctx context.Context, q Querier) ([]*Session, error) {
	return listSessions(ctx, q, `phase = 'LOST'`)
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
	// Lead: thời gian giữ chỗ trước giờ bắt đầu, chốt khi tạo.
	Lead time.Duration
}

// ListHoldingReservations trả các đặt trước chưa hủy có khung giờ kết thúc sau now.
func ListHoldingReservations(ctx context.Context, q Querier, now time.Time) ([]HoldingReservation, error) {
	rows, err := q.Query(ctx, `SELECT reservation_ref, profile, slots, slot_cost_bytes, starts_at,
		LEAST(ends_at, COALESCE(closed_at, ends_at)) AS hold_end, lead_minutes
		FROM reservations WHERE cancelled_at IS NULL AND LEAST(ends_at, COALESCE(closed_at, ends_at)) > $1`, now)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(r pgx.CollectableRow) (HoldingReservation, error) {
		var h HoldingReservation
		var lead int
		err := r.Scan(&h.Ref, &h.Profile, &h.Slots, &h.SlotCost, &h.StartsAt, &h.EndsAt, &lead)
		h.Lead = time.Duration(lead) * time.Minute
		return h, err
	})
}

// CountActive đếm phiên chưa kết thúc theo pha, ưu tiên, mức tài nguyên (chỉ số crucible_sessions).
func CountActive(ctx context.Context, q Querier) ([]ActiveCount, error) {
	rows, err := q.Query(ctx, `SELECT phase, priority, profile, count(*) FROM sessions
		WHERE phase IN ('PENDING', 'PROVISIONING', 'READY', 'EXPIRING') GROUP BY 1, 2, 3`)
	if err != nil {
		return nil, fmt.Errorf("đếm phiên: %w", err)
	}
	defer rows.Close()
	var out []ActiveCount
	for rows.Next() {
		var c ActiveCount
		if err := rows.Scan(&c.Phase, &c.Priority, &c.Profile, &c.Count); err != nil {
			return nil, fmt.Errorf("đếm phiên: %w", err)
		}
		out = append(out, c)
	}
	return out, rows.Err()
}

// ActiveCount là một dòng của CountActive.
type ActiveCount struct {
	Phase, Priority, Profile string
	Count                    int
}

// OutboxLag trả tuổi (giây) của sự kiện chưa gửi lâu nhất; 0 khi outbox trống.
func OutboxLag(ctx context.Context, q Querier) (float64, error) {
	var lag float64
	err := q.QueryRow(ctx, `SELECT COALESCE(EXTRACT(EPOCH FROM now() - min(created_at)), 0)::float8
		FROM crucible_outbox WHERE sent_at IS NULL`).Scan(&lag)
	if err != nil {
		return 0, fmt.Errorf("đọc độ trễ outbox: %w", err)
	}
	return lag, nil
}
