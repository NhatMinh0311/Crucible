package store

import (
	"context"
	"encoding/json"
	"errors"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

// OutboxEvent là một sự kiện đã ghi vào outbox (spec 018 FR-002).
type OutboxEvent struct {
	ID        uuid.UUID
	Sequence  int64
	Type      string
	CreatedAt time.Time
	SentAt    *time.Time
	Data      map[string]any
}

// ListSessionEvents trả các sự kiện có subject là mã phiên, theo thứ tự ghi.
func ListSessionEvents(ctx context.Context, q Querier, sessionID uuid.UUID) ([]OutboxEvent, error) {
	rows, err := q.Query(ctx, `SELECT id, sequence, type, created_at, sent_at, COALESCE(payload->'data', '{}'::jsonb)
		FROM crucible_outbox WHERE subject = $1 ORDER BY sequence`, sessionID.String())
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []OutboxEvent{}
	for rows.Next() {
		var e OutboxEvent
		var raw []byte
		if err := rows.Scan(&e.ID, &e.Sequence, &e.Type, &e.CreatedAt, &e.SentAt, &raw); err != nil {
			return nil, err
		}
		if err := json.Unmarshal(raw, &e.Data); err != nil || e.Data == nil {
			e.Data = map[string]any{}
		}
		out = append(out, e)
	}
	return out, rows.Err()
}

// SessionUsage là dòng sổ giờ máy của phiên (BR-M1.3).
type SessionUsage struct {
	QuotaAccountRef string
	WeekStart       time.Time
	Minutes         int
}

// GetSessionUsage trả dòng sổ giờ máy của phiên; nil khi chưa ghi.
func GetSessionUsage(ctx context.Context, q Querier, sessionID uuid.UUID) (*SessionUsage, error) {
	var u SessionUsage
	err := q.QueryRow(ctx, `SELECT quota_account_ref, week_start, minutes FROM usage_ledger WHERE session_id = $1`, sessionID).
		Scan(&u.QuotaAccountRef, &u.WeekStart, &u.Minutes)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return &u, nil
}
