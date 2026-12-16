package store

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

// Recording là bản ghi phiên (spec 009).
type Recording struct {
	SessionID       uuid.UUID
	StartedAt       time.Time
	Parts           int
	FinishedAt      *time.Time
	DurationSeconds *int
	SizeBytes       *int64
	DeletedAt       *time.Time
}

const recordingColumns = `session_id, started_at, parts, finished_at, duration_seconds, size_bytes, deleted_at`

func scanRecording(row pgx.Row) (*Recording, error) {
	var r Recording
	err := row.Scan(&r.SessionID, &r.StartedAt, &r.Parts, &r.FinishedAt, &r.DurationSeconds, &r.SizeBytes, &r.DeletedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	return &r, err
}

// StartRecording tạo bản ghi của phiên nếu chưa có và trả bản ghi hiện tại (mốc thời gian 0, số phần đã tải).
func StartRecording(ctx context.Context, q Querier, id uuid.UUID, at time.Time) (*Recording, error) {
	if _, err := q.Exec(ctx, `INSERT INTO recordings (session_id, started_at) VALUES ($1, $2) ON CONFLICT DO NOTHING`,
		id, at); err != nil {
		return nil, fmt.Errorf("tạo bản ghi: %w", err)
	}
	return GetRecording(ctx, q, id)
}

// GetRecording đọc bản ghi của phiên.
func GetRecording(ctx context.Context, q Querier, id uuid.UUID) (*Recording, error) {
	return scanRecording(q.QueryRow(ctx, `SELECT `+recordingColumns+` FROM recordings WHERE session_id = $1`, id))
}

// LockRecording khóa dòng bản ghi trong transaction.
func LockRecording(ctx context.Context, tx pgx.Tx, id uuid.UUID) (*Recording, error) {
	return scanRecording(tx.QueryRow(ctx, `SELECT `+recordingColumns+` FROM recordings WHERE session_id = $1 FOR UPDATE`, id))
}

// SetRecordingParts ghi số phần đã tải lên.
func SetRecordingParts(ctx context.Context, q Querier, id uuid.UUID, parts int) error {
	_, err := q.Exec(ctx, `UPDATE recordings SET parts = GREATEST(parts, $2) WHERE session_id = $1`, id, parts)
	return err
}

// FinishRecording ghi bản ghi đã ghép.
func FinishRecording(ctx context.Context, q Querier, id uuid.UUID, at time.Time, duration int, size int64) error {
	_, err := q.Exec(ctx, `UPDATE recordings SET finished_at = $2, duration_seconds = $3, size_bytes = $4
		WHERE session_id = $1`, id, at, duration, size)
	return err
}

// UnfinishedRecordings trả mã các phiên đã kết thúc mà bản ghi chưa ghép.
func UnfinishedRecordings(ctx context.Context, q Querier) ([]uuid.UUID, error) {
	rows, err := q.Query(ctx, `SELECT r.session_id FROM recordings r JOIN sessions s ON s.id = r.session_id
		WHERE r.finished_at IS NULL AND s.ended_at IS NOT NULL ORDER BY r.started_at`)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowTo[uuid.UUID])
}

// ExpiredRecordings trả mã các bản ghi đã ghép quá thời hạn giữ: examDays cho phiên EXAM, otherDays cho phiên khác,
// tính từ lúc phiên kết thúc (spec 009 FR-010).
func ExpiredRecordings(ctx context.Context, q Querier, now time.Time, examDays, otherDays int) ([]uuid.UUID, error) {
	rows, err := q.Query(ctx, `SELECT r.session_id FROM recordings r JOIN sessions s ON s.id = r.session_id
		WHERE r.finished_at IS NOT NULL AND r.deleted_at IS NULL AND s.ended_at IS NOT NULL
		AND s.ended_at < $1::timestamptz - make_interval(days => CASE WHEN s.priority = 'EXAM' THEN $2::int ELSE $3::int END)`,
		now, examDays, otherDays)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowTo[uuid.UUID])
}

// MarkRecordingDeleted ghi bản ghi đã bị xóa theo thời hạn giữ.
func MarkRecordingDeleted(ctx context.Context, q Querier, id uuid.UUID, at time.Time) error {
	_, err := q.Exec(ctx, `UPDATE recordings SET deleted_at = $2 WHERE session_id = $1`, id, at)
	return err
}
