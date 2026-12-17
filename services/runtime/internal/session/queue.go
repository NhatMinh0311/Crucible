package session

import (
	"context"
	"encoding/json"
	"fmt"
	"slices"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/settings"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Kick yêu cầu vòng xếp hàng chạy sớm (khi có phiên mới, phiên kết thúc, đặt trước thay đổi).
func (s *Service) Kick() {
	select {
	case s.kick <- struct{}{}:
	default:
	}
}

// RefreshMemory đọc lại bộ nhớ của máy phiên; lỗi thì giữ giá trị trước (spec 006 mục 6).
// Lần đọc cũng là lần theo dõi máy phiên (BR-M1.11): lỗi liên tục quá LabLostAfter thì đánh dấu mất kết nối, đọc được
// lại thì dọn phiên LOST.
func (s *Service) RefreshMemory(ctx context.Context) {
	rctx, cancel := context.WithTimeout(ctx, 5*time.Second) // đứt mạng không chặn vòng Run quá lâu (AC-R4.1)
	total, err := s.drv.MemoryTotal(rctx)
	cancel()
	s.labUp.Store(err == nil)
	if err != nil {
		s.log.Warn("đọc bộ nhớ của máy phiên", "err", err)
		s.labFailed(ctx)
		return
	}
	s.memTotal.Store(total)
	s.labResponded(ctx)
}

// Available trả bộ nhớ dành cho phiên: tổng bộ nhớ của máy phiên trừ LAB_RESERVED_MEMORY; 0 khi chưa biết.
func (s *Service) Available() int64 {
	if s.labLost.Load() {
		return 0 // FR-003: không cấp phiên khi máy phiên mất kết nối; phiên chờ ở PENDING
	}
	total := s.memTotal.Load()
	if total == 0 {
		return 0
	}
	return max(0, total-s.opts.LabReservedMemory)
}

// Settings trả tham số nghiệp vụ hiện hành.
func (s *Service) Settings(ctx context.Context) settings.Values { return s.settings.Get(ctx) }

// Costs trả bảng chi phí của bản cài đặt.
func (s *Service) Costs() capacity.Costs { return s.costs }

func network(sess *store.Session) string {
	var env struct {
		Network string `json:"network"`
	}
	_ = json.Unmarshal(sess.Environment, &env)
	return env.Network
}

func pendingOf(sessions []*store.Session, costs capacity.Costs) []capacity.Pending {
	out := make([]capacity.Pending, 0, len(sessions))
	for _, p := range sessions {
		ref := ""
		if p.ReservationRef != nil {
			ref = *p.ReservationRef
		}
		out = append(out, capacity.Pending{ID: p.ID.String(), Priority: p.Priority, CreatedAt: p.CreatedAt,
			Profile: p.Profile, Bytes: costs.Session(p.Profile, network(p)), ReservationRef: ref,
			TTL: minutes(p.TTLMinutes)})
	}
	return out
}

// RunQueue chạy một lượt xếp hàng (CR-MOD-M1 mục 5.2): hủy phiên chờ quá hạn, cấp phiên theo capacity.Admit trong một
// transaction giữ khóa sức chứa, rồi dựng môi trường cho các phiên được cấp sau khi commit.
func (s *Service) RunQueue(ctx context.Context) {
	var admitted []*store.Session
	var expired []uuid.UUID
	err := s.store.InTx(ctx, func(tx pgx.Tx) error {
		admitted, expired = nil, nil
		if err := store.LockCapacity(ctx, tx); err != nil {
			return err
		}
		now := s.now()
		vals := s.settings.Get(ctx)
		pending, err := store.LockPending(ctx, tx)
		if err != nil {
			return err
		}
		waiting := pending[:0:0]
		var timedOut []*store.Session
		for _, p := range pending {
			if now.Sub(p.CreatedAt) >= vals.QueueTimeout {
				timedOut = append(timedOut, p)
				continue
			}
			waiting = append(waiting, p)
		}
		// Ghi sổ giờ máy cho mọi phiên quá hạn chờ trước rồi mới cập nhật phiên. Xen kẽ hai bước thì giao dịch này giữ
		// dòng phiên đã cập nhật trong lúc chờ khóa tài khoản (khóa ngoại của sổ), còn tạo phiên giữ khóa tài khoản và
		// chờ dòng phiên đó ở chỉ mục sessions_one_active: deadlock (review PR #72).
		for _, p := range timedOut {
			if err := s.finishQueued(ctx, tx, p); err != nil {
				return err
			}
		}
		for _, p := range timedOut {
			if err := s.failQueued(ctx, tx, p); err != nil {
				return err
			}
			expired = append(expired, p.ID)
		}
		st, err := s.capacityState(ctx, tx, now)
		if err != nil {
			return err
		}
		byID := map[string]*store.Session{}
		for _, p := range waiting {
			byID[p.ID.String()] = p
		}
		for _, d := range capacity.Admit(st, pendingOf(waiting, s.costs)) {
			sess := byID[d.ID]
			at := now
			sess.Phase, sess.AdmittedAt, sess.CapacityBytes, sess.ReservedSlot = store.PhaseProvisioning, &at, d.Bytes, d.Reserved
			if err := store.UpdateSession(ctx, tx, sess); err != nil {
				return err
			}
			admitted = append(admitted, sess)
		}
		return nil
	})
	if err != nil {
		s.log.Error("vòng xếp hàng", "err", err)
		return
	}
	for _, id := range expired {
		s.log.Info("phiên chờ quá hạn", "session", id)
	}
	for _, sess := range admitted {
		s.startProvision(sess)
	}
}

// capacityState đọc trạng thái sức chứa trong transaction đang giữ khóa sức chứa.
func (s *Service) capacityState(ctx context.Context, tx pgx.Tx, now time.Time) (capacity.State, error) {
	st := capacity.State{Available: s.Available(), Now: now}
	reservations, err := store.ListHoldingReservations(ctx, tx, now)
	if err != nil {
		return st, err
	}
	for _, r := range reservations {
		st.Reservations = append(st.Reservations, capacity.Reservation{ID: r.Ref, Ref: r.Ref, Profile: r.Profile,
			Slots: r.Slots, SlotCost: r.SlotCost, HoldFrom: r.StartsAt.Add(-r.Lead), HoldTo: r.EndsAt})
	}
	admitted, err := store.ListAdmitted(ctx, tx)
	if err != nil {
		return st, err
	}
	for _, a := range admitted {
		ref := ""
		if a.ReservationRef != nil {
			ref = *a.ReservationRef
		}
		bytes := a.CapacityBytes
		if bytes == 0 {
			// Phiên được cấp trước migration 0002 (cột mặc định 0) vẫn chiếm bộ nhớ của máy phiên; tính theo chi phí
			// hiện tại thay vì coi như không dùng gì (review M1, P2).
			bytes = s.costs.Session(a.Profile, network(a))
		}
		st.Active = append(st.Active, capacity.Active{Bytes: bytes, Reserved: a.ReservedSlot, ReservationID: ref})
	}
	return st, nil
}

// finishQueued đặt phiên quá hạn chờ sang FAILED QUEUE_TIMEOUT và ghi sổ giờ máy; failQueued ghi phiên và sự kiện.
func (s *Service) finishQueued(ctx context.Context, tx pgx.Tx, sess *store.Session) error {
	reason, detail := string(api.EndReasonQUEUETIMEOUT), "Chờ cấp tài nguyên quá thời gian cho phép"
	now := s.now()
	sess.Phase, sess.EndReason, sess.FailureDetail, sess.EndedAt = store.PhaseFailed, &reason, &detail, &now
	return s.finish(ctx, tx, sess)
}

func (s *Service) failQueued(ctx context.Context, tx pgx.Tx, sess *store.Session) error {
	if err := store.UpdateSession(ctx, tx, sess); err != nil {
		return err
	}
	_, err := s.events.Write(ctx, tx, events.SessionFailed, sess.ID.String(), map[string]any{
		"sessionId": sess.ID, "endReason": *sess.EndReason, "detail": *sess.FailureDetail, "labels": sess.Labels,
	})
	return err
}

// View đọc phiên theo lược đồ của hợp đồng, kèm vị trí trong hàng đợi khi phiên đang chờ (R04).
func (s *Service) View(ctx context.Context, id uuid.UUID) (api.Session, error) {
	sess, err := s.Get(ctx, id)
	if err != nil {
		return api.Session{}, err
	}
	out := ToAPI(sess)
	if sess.Phase != store.PhasePending {
		return out, nil
	}
	pending, err := store.ListPending(ctx, s.store.Pool)
	if err != nil {
		return out, fmt.Errorf("đọc hàng đợi: %w", err)
	}
	ps := pendingOf(pending, s.costs)
	capacity.Order(ps)
	if i := slices.IndexFunc(ps, func(p capacity.Pending) bool { return p.ID == id.String() }); i >= 0 {
		pos := i + 1
		out.QueuePosition = &pos
	}
	return out, nil
}

func minutes(n int) time.Duration { return time.Duration(n) * time.Minute }
