package store

import (
	"context"
	"fmt"
	"strings"
	"time"

	"github.com/google/uuid"
)

// SessionFilter là bộ lọc của listSessions (spec 015 FR-001).
type SessionFilter struct {
	Phases   []string
	Priority string
	Owner    *uuid.UUID
}

func (f SessionFilter) where() (string, []any) {
	var conds []string
	var args []any
	if len(f.Phases) > 0 {
		args = append(args, f.Phases)
		conds = append(conds, fmt.Sprintf("phase = ANY($%d)", len(args)))
	}
	if f.Priority != "" {
		args = append(args, f.Priority)
		conds = append(conds, fmt.Sprintf("priority = $%d", len(args)))
	}
	if f.Owner != nil {
		args = append(args, *f.Owner)
		conds = append(conds, fmt.Sprintf("owner_user_id = $%d", len(args)))
	}
	if len(conds) == 0 {
		return "TRUE", args
	}
	return strings.Join(conds, " AND "), args
}

// ListSessionsPage trả một trang phiên khớp bộ lọc, mới nhất trước, kèm tổng số.
func ListSessionsPage(ctx context.Context, q Querier, f SessionFilter, limit, offset int) ([]*Session, int, error) {
	where, args := f.where()
	var total int
	if err := q.QueryRow(ctx, `SELECT count(*) FROM sessions WHERE `+where, args...).Scan(&total); err != nil {
		return nil, 0, err
	}
	args = append(args, limit, offset)
	out, err := querySessions(ctx, q, fmt.Sprintf(`SELECT `+sessionColumns+` FROM sessions WHERE `+where+
		` ORDER BY created_at DESC, id DESC LIMIT $%d OFFSET $%d`, len(args)-1, len(args)), args...)
	return out, total, err
}

// ListSessionsAll trả mọi phiên khớp bộ lọc, tối đa limit phiên mới nhất (sắp theo CPU, vị trí hàng đợi ở tầng trên).
func ListSessionsAll(ctx context.Context, q Querier, f SessionFilter, limit int) ([]*Session, error) {
	where, args := f.where()
	args = append(args, limit)
	return querySessions(ctx, q, fmt.Sprintf(`SELECT `+sessionColumns+` FROM sessions WHERE `+where+
		` ORDER BY created_at DESC, id DESC LIMIT $%d`, len(args)), args...)
}

// ListReservationsBetween trả đặt trước chưa hủy có khung giờ giao với [from, to), sắp theo giờ bắt đầu.
func ListReservationsBetween(ctx context.Context, q Querier, from, to time.Time) ([]*Reservation, error) {
	rows, err := q.Query(ctx, `SELECT `+reservationColumns+` FROM reservations
		WHERE cancelled_at IS NULL AND starts_at < $2 AND LEAST(ends_at, COALESCE(closed_at, ends_at)) > $1
		ORDER BY starts_at, id`, from, to)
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

// CountSessions trả số phiên chờ và số phiên đã cấp chưa kết thúc.
func CountSessions(ctx context.Context, q Querier) (pending, running int, err error) {
	err = q.QueryRow(ctx, `SELECT count(*) FILTER (WHERE phase = 'PENDING'),
		count(*) FILTER (WHERE phase IN ('PROVISIONING', 'READY', 'EXPIRING')) FROM sessions
		WHERE phase IN ('PENDING', 'PROVISIONING', 'READY', 'EXPIRING')`).Scan(&pending, &running)
	return pending, running, err
}
