package store

import (
	"context"
	"fmt"
	"time"

	"github.com/google/uuid"
)

// Violation là một lần phát hiện dùng CPU bất thường (BR-M1.25).
type Violation struct {
	ID          uuid.UUID
	SessionID   uuid.UUID
	OwnerUserID uuid.UUID
	Priority    string
	DetectedAt  time.Time
	CPURatio    float64
	Action      string
}

// InsertViolation ghi một lần phát hiện.
func InsertViolation(ctx context.Context, q Querier, v Violation) error {
	_, err := q.Exec(ctx, `INSERT INTO resource_violations (id, session_id, owner_user_id, priority, detected_at, cpu_ratio, action)
		VALUES ($1, $2, $3, $4, $5, $6, $7)`, v.ID, v.SessionID, v.OwnerUserID, v.Priority, v.DetectedAt, v.CPURatio, v.Action)
	if err != nil {
		return fmt.Errorf("ghi lần phát hiện: %w", err)
	}
	return nil
}

// SetViolationAction cập nhật cách xử lý cuối cùng của một lần phát hiện.
func SetViolationAction(ctx context.Context, q Querier, id uuid.UUID, action string) error {
	if _, err := q.Exec(ctx, `UPDATE resource_violations SET action = $2 WHERE id = $1`, id, action); err != nil {
		return fmt.Errorf("cập nhật lần phát hiện: %w", err)
	}
	return nil
}

// ViolationFilter lọc lần phát hiện cho listResourceViolations.
type ViolationFilter struct {
	OwnerUserID *uuid.UUID
	Since       *time.Time
	Limit       int
}

// ListViolations trả các lần phát hiện, mới nhất trước.
func ListViolations(ctx context.Context, q Querier, f ViolationFilter) ([]Violation, error) {
	rows, err := q.Query(ctx, `SELECT id, session_id, owner_user_id, priority, detected_at, cpu_ratio::float8, action
		FROM resource_violations
		WHERE ($1::uuid IS NULL OR owner_user_id = $1) AND ($2::timestamptz IS NULL OR detected_at >= $2)
		ORDER BY detected_at DESC, id DESC LIMIT $3`, f.OwnerUserID, f.Since, f.Limit)
	if err != nil {
		return nil, fmt.Errorf("đọc lần phát hiện: %w", err)
	}
	defer rows.Close()
	out := []Violation{}
	for rows.Next() {
		var v Violation
		if err := rows.Scan(&v.ID, &v.SessionID, &v.OwnerUserID, &v.Priority, &v.DetectedAt, &v.CPURatio, &v.Action); err != nil {
			return nil, fmt.Errorf("đọc lần phát hiện: %w", err)
		}
		out = append(out, v)
	}
	return out, rows.Err()
}
