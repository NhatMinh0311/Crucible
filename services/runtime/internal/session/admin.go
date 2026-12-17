package session

import (
	"cmp"
	"context"
	"fmt"
	"slices"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Dữ liệu cho trang quản trị SCR-40 (spec 015).

// profileOrder: thứ tự của enum Profile trong hợp đồng (LabStatus.profiles).
var profileOrder = []api.Profile{api.Small, api.Medium}

// liveStat là mẫu tài nguyên gần nhất của một phiên đang chạy.
type liveStat struct {
	at      time.Time
	ns      uint64
	memory  int64
	ratio   float64
	hasRate bool
}

// recordLive ghi mẫu mới; tỉ lệ CPU tính giữa hai lần lấy mẫu liên tiếp so với số CPU của mức tài nguyên.
func (s *Service) recordLive(sess *store.Session, memory int64, ns uint64) {
	now := s.now()
	s.liveMu.Lock()
	defer s.liveMu.Unlock()
	cur := liveStat{at: now, ns: ns, memory: memory}
	if prev, ok := s.live[sess.ID]; ok && ns >= prev.ns && now.After(prev.at) {
		if cpus := profiles[api.Profile(sess.Profile)].cpus; cpus > 0 {
			cur.ratio = float64(ns-prev.ns) / (float64(now.Sub(prev.at).Nanoseconds()) * float64(cpus))
			cur.hasRate = true
		}
	}
	s.live[sess.ID] = cur
}

// dropLive bỏ mẫu của phiên không còn chạy.
func (s *Service) dropLive(seen map[uuid.UUID]bool) {
	s.liveMu.Lock()
	defer s.liveMu.Unlock()
	for id := range s.live {
		if !seen[id] {
			delete(s.live, id)
		}
	}
}

func (s *Service) liveOf(id uuid.UUID) (liveStat, bool) {
	s.liveMu.Lock()
	defer s.liveMu.Unlock()
	l, ok := s.live[id]
	return l, ok
}

// ListSort là cách sắp của listSessions.
type ListSort string

const (
	SortCreatedAt     ListSort = "createdAt"
	SortCPU           ListSort = "cpu"
	SortQueuePosition ListSort = "queuePosition"
)

// sortCap: số phiên tối đa được nạp khi sắp theo CPU hoặc vị trí hàng đợi (sắp trong bộ nhớ). Hai cách sắp này dùng
// cho phiên chưa kết thúc, vốn bị giới hạn bởi sức chứa và hạn mức đồng thời.
const sortCap = 5000

// AdminList trả một trang phiên cho quản trị kèm tổng số (spec 015 FR-001).
func (s *Service) AdminList(ctx context.Context, f store.SessionFilter, sort ListSort, page, size int) ([]api.AdminSession, int, error) {
	if len(f.Phases) == 0 {
		f.Phases = []string{store.PhasePending, store.PhaseProvisioning, store.PhaseReady, store.PhaseExpiring}
	}
	if sort != SortCreatedAt && sort != "" &&
		(slices.Contains(f.Phases, store.PhaseTerminated) || slices.Contains(f.Phases, store.PhaseFailed)) {
		// Sắp trong bộ nhớ chỉ cho phiên chưa kết thúc, vốn bị giới hạn bởi sức chứa (hợp đồng listSessions).
		return nil, 0, problem.Validation("sort cpu, queuePosition chỉ dùng với pha chưa kết thúc và LOST")
	}
	positions, err := s.queuePositions(ctx)
	if err != nil {
		return nil, 0, err
	}
	var rows []*store.Session
	total := 0
	if sort == SortCreatedAt || sort == "" {
		rows, total, err = store.ListSessionsPage(ctx, s.store.Pool, f, size, page*size)
		if err != nil {
			return nil, 0, err
		}
	} else {
		all, err := store.ListSessionsAll(ctx, s.store.Pool, f, sortCap)
		if err != nil {
			return nil, 0, err
		}
		total = len(all)
		items := make([]api.AdminSession, len(all))
		for i, sess := range all {
			items[i] = s.adminView(sess, positions)
		}
		// Sắp ổn định: khóa chính rồi thời điểm tạo mới nhất trước, mã phiên; phần tử thiếu khóa xếp sau.
		slices.SortStableFunc(items, func(a, b api.AdminSession) int {
			var c int
			if sort == SortCPU {
				c = cmpMissingLast(a.CpuRatio, b.CpuRatio, true)
			} else {
				c = cmpMissingLast(a.QueuePosition, b.QueuePosition, false)
			}
			if c != 0 {
				return c
			}
			if c = b.CreatedAt.Compare(a.CreatedAt); c != 0 {
				return c
			}
			return cmp.Compare(a.Id.String(), b.Id.String())
		})
		from := min(page*size, len(items))
		return items[from:min(from+size, len(items))], total, nil
	}
	out := make([]api.AdminSession, len(rows))
	for i, sess := range rows {
		out[i] = s.adminView(sess, positions)
	}
	return out, total, nil
}

func cmpMissingLast[T cmp.Ordered](a, b *T, desc bool) int {
	switch {
	case a == nil && b == nil:
		return 0
	case a == nil:
		return 1
	case b == nil:
		return -1
	case desc:
		return cmp.Compare(*b, *a)
	default:
		return cmp.Compare(*a, *b)
	}
}

// queuePositions trả vị trí trong hàng đợi của các phiên đang chờ (cùng thứ tự với vòng xếp hàng, R04).
func (s *Service) queuePositions(ctx context.Context) (map[uuid.UUID]int, error) {
	pending, err := store.ListPending(ctx, s.store.Pool)
	if err != nil {
		return nil, fmt.Errorf("đọc hàng đợi: %w", err)
	}
	ps := pendingOf(pending, s.costs)
	capacity.Order(ps)
	out := make(map[uuid.UUID]int, len(ps))
	for i, p := range ps {
		if id, err := uuid.Parse(p.ID); err == nil {
			out[id] = i + 1
		}
	}
	return out, nil
}

func (s *Service) adminView(sess *store.Session, positions map[uuid.UUID]int) api.AdminSession {
	v := ToAPI(sess)
	out := api.AdminSession{
		Id: v.Id, Phase: v.Phase, Priority: v.Priority, OwnerUserId: v.OwnerUserId, CreatedAt: v.CreatedAt.UTC(),
		ReadyAt: utcPtr(v.ReadyAt), ExpiresAt: utcPtr(v.ExpiresAt), EndedAt: utcPtr(v.EndedAt), EndReason: v.EndReason,
		FailureDetail: v.FailureDetail, Labels: v.Labels, ResourceUsage: v.ResourceUsage,
		Profile: api.Profile(sess.Profile), Image: sess.Image, QuotaAccountRef: sess.QuotaAccountRef,
		ReservationRef: sess.ReservationRef, TtlMinutes: v.TtlMinutes,
	}
	if out.Labels == nil {
		out.Labels = map[string]string{}
	}
	if pos, ok := positions[sess.ID]; ok && sess.Phase == store.PhasePending {
		out.QueuePosition = &pos
	}
	if sess.Phase == store.PhaseReady || sess.Phase == store.PhaseExpiring {
		if l, ok := s.liveOf(sess.ID); ok {
			mem := l.memory
			out.MemoryBytes = &mem
			if l.hasRate {
				r := float32(l.ratio)
				out.CpuRatio = &r
			}
		}
	}
	return out
}

func utcPtr(t *time.Time) *time.Time {
	if t == nil {
		return nil
	}
	u := t.UTC()
	return &u
}

// LabStatus trả trạng thái máy phiên và sức chứa hiện tại (spec 015 FR-003).
func (s *Service) LabStatus(ctx context.Context) (api.LabStatus, error) {
	now := s.now()
	out := api.LabStatus{
		Connected:            s.labUp.Load() && !s.labLost.Load(),
		Runtime:              s.opts.SessionRuntime,
		MemoryTotalBytes:     s.memTotal.Load(),
		ReservedMemoryBytes:  s.opts.LabReservedMemory,
		AvailableMemoryBytes: s.Available(),
		Profiles:             []api.ProfileCapacity{},
	}
	if out.Runtime == "" {
		out.Runtime = "runc"
	}
	if ok := s.labOKAt.Load(); ok != 0 {
		t := time.Unix(0, ok).UTC()
		out.LastSeenAt = &t
	}
	if s.labLost.Load() {
		if at := s.labLostAt.Load(); at != 0 {
			t := time.Unix(0, at).UTC()
			out.LostSince = &t
		}
	}
	// Số phiên và sức chứa đọc trong cùng một ảnh chụp, như Snapshot của chỉ số.
	var st capacity.State
	err := pgx.BeginTxFunc(ctx, s.store.Pool, pgx.TxOptions{AccessMode: pgx.ReadOnly, IsoLevel: pgx.RepeatableRead}, func(tx pgx.Tx) error {
		var err error
		if out.PendingSessions, out.RunningSessions, err = store.CountSessions(ctx, tx); err != nil {
			return err
		}
		st, err = s.capacityState(ctx, tx, now)
		return err
	})
	if err != nil {
		return out, err
	}
	// Cùng cách tính với crucible_capacity_slots: một chỗ là chi phí phiên network none (hợp đồng ProfileCapacity).
	used, reserved := st.Usage()
	for _, p := range profileOrder {
		slot := s.costs.Session(string(p), "none")
		if slot <= 0 {
			continue
		}
		out.Profiles = append(out.Profiles, api.ProfileCapacity{
			Profile: p, SlotMemoryBytes: slot,
			TotalSlots:    int(st.Available / slot),
			UsedSlots:     int(ceilDiv(used, slot)),
			ReservedSlots: int(ceilDiv(reserved, slot)),
			FreeSlots:     int(max(0, st.Available-used-reserved) / slot),
		})
	}
	return out, nil
}

func ceilDiv(a, b int64) int64 { return (a + b - 1) / b }

// SessionEvents trả các sự kiện outbox của phiên theo thứ tự ghi (spec 018 FR-002).
func (s *Service) SessionEvents(ctx context.Context, id uuid.UUID) ([]store.OutboxEvent, error) {
	return store.ListSessionEvents(ctx, s.store.Pool, id)
}

// SessionUsage trả dòng sổ giờ máy của phiên; nil khi chưa ghi.
func (s *Service) SessionUsage(ctx context.Context, id uuid.UUID) (*store.SessionUsage, error) {
	return store.GetSessionUsage(ctx, s.store.Pool, id)
}
