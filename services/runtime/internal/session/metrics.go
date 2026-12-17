package session

import (
	"context"
	"fmt"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// admittedAt trả thời điểm phiên được cấp chỗ (đầu của crucible_session_ready_seconds); phiên thiếu dữ liệu thì dùng
// lúc bắt đầu dựng.
func admittedAt(sess *store.Session, fallback time.Time) time.Time {
	if sess != nil && sess.AdmittedAt != nil {
		return *sess.AdmittedAt
	}
	return fallback
}

// Snapshot đọc trạng thái cho chỉ số tính lúc lấy mẫu (spec 011 FR-002). Đọc trong một transaction chỉ đọc, REPEATABLE
// READ để ba truy vấn cùng một ảnh chụp, không giữ khóa sức chứa nên không chặn vòng xếp hàng.
func (s *Service) Snapshot(ctx context.Context) (metrics.Snapshot, error) {
	out := metrics.Snapshot{LabUp: s.labUp.Load(), SlotCost: map[string]int64{}}
	// Theo bảng chi phí (mức tài nguyên của CR-DOC-04 mục 10): mức không có trong bảng sẽ chỉ còn chi phí sandbox và cho số
	// chỗ sai.
	for p := range s.costs.Profiles {
		out.SlotCost[p] = s.costs.Session(p, "none")
	}
	var st capacity.State
	err := pgx.BeginTxFunc(ctx, s.store.Pool, pgx.TxOptions{AccessMode: pgx.ReadOnly, IsoLevel: pgx.RepeatableRead}, func(tx pgx.Tx) error {
		counts, err := store.CountActive(ctx, tx)
		if err != nil {
			return err
		}
		for _, c := range counts {
			out.Sessions = append(out.Sessions, metrics.SessionCount{Phase: c.Phase, Priority: c.Priority, Profile: c.Profile, Count: c.Count})
		}
		if out.OutboxLag, err = store.OutboxLag(ctx, tx); err != nil {
			return err
		}
		st, err = s.capacityState(ctx, tx, s.now())
		return err
	})
	if err != nil {
		return out, fmt.Errorf("đọc trạng thái cho chỉ số: %w", err)
	}
	out.CapacityTotal = st.Available
	out.CapacityUsed, out.CapacityReserved = st.Usage()
	return out, nil
}
