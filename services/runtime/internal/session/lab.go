package session

import (
	"context"
	"errors"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Mất máy phiên (BR-M1.11, CR-DOC-01 AC-R4.1, spec 014).

func (s *Service) labLostAfter() time.Duration {
	if s.opts.LabLostAfter > 0 {
		return s.opts.LabLostAfter
	}
	return 45 * time.Second
}

// LabLost cho biết đang coi máy phiên mất kết nối.
func (s *Service) LabLost() bool { return s.labLost.Load() }

// labFailed xét lần đọc máy phiên lỗi: lỗi liên tục quá LabLostAfter kể từ lần thành công gần nhất thì đánh dấu mất kết
// nối. Chưa từng đọc được lần nào thì không đánh dấu (khởi động khi máy phiên chưa sẵn sàng: chưa có phiên nào chạy).
func (s *Service) labFailed(ctx context.Context) {
	if s.labLost.Load() {
		// Quét lại mỗi lần đọc lỗi: bắt phiên vừa READY sau lần quét trước (lần dựng đang chạy dở lúc mất kết nối).
		s.markLost(ctx, s.now())
		return
	}
	ok := s.labOKAt.Load()
	if ok == 0 || s.now().Sub(time.Unix(0, ok)) <= s.labLostAfter() {
		return
	}
	lostAt := s.now() // lostSince của getLabStatus bằng lostAt của các phiên chuyển LOST
	s.labLostAt.Store(lostAt.UnixNano())
	s.labLost.Store(true)
	s.lostPending.Store(true)
	s.log.Error("máy phiên mất kết nối", "since", time.Unix(0, ok).UTC())
	s.markLost(ctx, lostAt)
}

// labResponded ghi lần đọc thành công; đang mất kết nối thì dọn phiên LOST ở nền.
func (s *Service) labResponded(ctx context.Context) {
	s.labOKAt.Store(s.now().UnixNano())
	if !s.lostPending.Load() {
		if s.labLost.CompareAndSwap(true, false) {
			s.Kick()
		}
		return
	}
	if s.recovering.CompareAndSwap(false, true) {
		s.wg.Go(func() {
			defer s.recovering.Store(false)
			// Dọn trước rồi mới mở lại hàng đợi; còn môi trường xóa lỗi thì vẫn mở, thử dọn lại ở lần đọc sau (plan 014).
			if s.recoverLost(ctx) {
				s.lostPending.Store(false)
			}
			// Máy phiên lỗi lại trong lúc dọn thì giữ hàng đợi đóng tới lần đọc thành công sau.
			if s.labUp.Load() && s.labLost.CompareAndSwap(true, false) {
				s.log.Info("máy phiên kết nối lại")
				s.Kick()
			}
		})
	}
}

// markLost chuyển phiên đang chạy sang LOST và phiên đang dựng sang FAILED (FR-001, FR-002); phiên chờ giữ nguyên.
func (s *Service) markLost(ctx context.Context, lostAt time.Time) {
	active, err := store.ListActiveSessions(ctx, s.store.Pool)
	if err != nil {
		s.log.Error("đọc phiên khi mất máy phiên", "err", err)
		return
	}
	for _, sess := range active {
		switch sess.Phase {
		case store.PhaseReady, store.PhaseExpiring:
			s.loseSession(ctx, sess.ID, lostAt)
		case store.PhaseProvisioning:
			s.failProvision(sess.ID, "Máy phiên mất kết nối khi dựng môi trường")
			s.mu.Lock()
			if cancel, ok := s.provisions[sess.ID]; ok {
				cancel()
			}
			s.mu.Unlock()
		}
	}
}

// loseSession: READY, EXPIRING sang LOST, ghi giờ máy tới lostAt, phát runtime.session.lost, đóng terminal.
func (s *Service) loseSession(ctx context.Context, id uuid.UUID, lostAt time.Time) {
	_, err := s.transition(ctx, id, func(tx pgx.Tx, sess *store.Session) error {
		if sess.Phase != store.PhaseReady && sess.Phase != store.PhaseExpiring {
			return errSkip
		}
		end := lostAt
		if sess.ExpiresAt != nil && sess.ExpiresAt.Before(end) {
			end = *sess.ExpiresAt
		}
		used := 0
		if sess.ReadyAt != nil {
			used = capacity.UsedMinutes(*sess.ReadyAt, end)
		}
		sess.Phase, sess.EndedAt, sess.UsedMinutes = store.PhaseLost, &end, &used
		if err := s.finish(ctx, tx, sess); err != nil {
			return err
		}
		_, err := s.events.Write(ctx, tx, events.SessionLost, id.String(), map[string]any{
			"sessionId": id, "lostAt": lostAt, "labels": sess.Labels,
		})
		return err
	})
	if err != nil {
		if !errors.Is(err, errSkip) {
			s.log.Error("chuyển phiên LOST", "session", id, "err", err)
		}
		return
	}
	s.mu.Lock()
	delete(s.activity, id)
	s.mu.Unlock()
	s.notifier.CloseSession(id, string(api.EndReasonNODELOST))
}

// recoverLost xóa môi trường của phiên LOST rồi chuyển TERMINATED lý do NODE_LOST (FR-005); trả false khi còn phiên
// chưa dọn được (thử lại ở lần đọc sau).
func (s *Service) recoverLost(ctx context.Context) bool {
	lost, err := store.ListLost(ctx, s.store.Pool)
	if err != nil {
		s.log.Warn("đọc phiên LOST", "err", err)
		return false
	}
	done := true
	for _, sess := range lost {
		if sess.ContainerID != nil {
			dctx, cancel := context.WithTimeout(ctx, time.Minute) // mạng đứt giữa lúc dọn không giữ hàng đợi đóng mãi
			err := s.drv.Destroy(dctx, *sess.ContainerID)
			cancel()
			if err != nil {
				s.log.Warn("xóa môi trường của phiên LOST", "session", sess.ID, "err", err)
				done = false
				continue
			}
		}
		_, err := s.transition(ctx, sess.ID, func(tx pgx.Tx, x *store.Session) error {
			if x.Phase != store.PhaseLost {
				return errSkip
			}
			r := string(api.EndReasonNODELOST)
			x.Phase, x.EndReason = store.PhaseTerminated, &r
			used := 0
			if x.UsedMinutes != nil {
				used = *x.UsedMinutes
			}
			data := map[string]any{"sessionId": x.ID, "endReason": r, "endedAt": x.EndedAt, "usedMinutes": used,
				"labels": x.Labels}
			if x.ReadyAt != nil {
				data["resourceUsage"] = usage(x)
			}
			_, err := s.events.Write(ctx, tx, events.SessionTerminated, x.ID.String(), data)
			return err
		})
		if err != nil && !errors.Is(err, errSkip) {
			s.log.Warn("kết thúc phiên LOST", "session", sess.ID, "err", err)
			done = false
		}
	}
	return done
}

// ReconcileOrphans là lượt đối soát định kỳ (BR-M1.12, AC-R4.2, spec 014 FR-006): xóa tài nguyên mang nhãn của Crucible
// không thuộc phiên chưa kết thúc, kết thúc phiên đang chạy mà container không còn. Tài nguyên của phiên PROVISIONING
// (mạng, bộ chuyển tiếp của phiên mirror được tạo trước container) và phiên chờ dọn sau khi mất máy phiên được giữ.
// Liệt kê tài nguyên trước khi đọc phiên: phiên được cấp sau lúc liệt kê không có tài nguyên nào trong danh sách.
func (s *Service) ReconcileOrphans(ctx context.Context) {
	// Phiên READY từ lúc liệt kê trở đi có thể chưa có container trong danh sách: giữ, không xét mất container.
	listedAt := s.now()
	instances, err := s.drv.List(ctx)
	if err != nil {
		s.log.Warn("liệt kê môi trường để đối soát", "err", err)
		return
	}
	active, err := store.ListActiveSessions(ctx, s.store.Pool)
	if err != nil {
		s.log.Warn("đọc phiên để đối soát", "err", err)
		return
	}
	lost, err := store.ListLost(ctx, s.store.Pool)
	if err != nil {
		s.log.Warn("đọc phiên LOST để đối soát", "err", err)
		return
	}
	keepSession := map[uuid.UUID]bool{}
	running := map[uuid.UUID]*store.Session{}
	for _, sess := range append(active, lost...) {
		switch sess.Phase {
		case store.PhaseReady, store.PhaseExpiring:
			if sess.ReadyAt != nil && sess.ReadyAt.Before(listedAt) {
				running[sess.ID] = sess
			} else {
				keepSession[sess.ID] = true
			}
		default:
			keepSession[sess.ID] = true // PROVISIONING, LOST (dọn khi kết nối lại), PENDING
		}
	}
	found := map[uuid.UUID]bool{}
	orphans := map[string]int{"container": 0, "network": 0}
	for _, in := range instances {
		if keepSession[in.SessionID] {
			continue
		}
		if sess, ok := running[in.SessionID]; ok && sess.ContainerID != nil && in.Handle == *sess.ContainerID {
			found[sess.ID] = true
			continue // container đã dừng được xử lý theo sự kiện dừng (BR-M1.17)
		}
		kind := "container"
		if strings.HasPrefix(in.Handle, "network:") {
			kind = "network"
		}
		orphans[kind]++
		if err := s.drv.Destroy(ctx, in.Handle); err != nil {
			s.log.Warn("xóa môi trường mồ côi", "handle", in.Handle, "err", err)
		}
	}
	for kind, n := range orphans {
		metrics.OrphanResources.WithLabelValues(kind).Set(float64(n))
	}
	for id := range running {
		if !found[id] {
			// Container bị xóa ngoài runtime-api: BR-M1.12, lý do ADMIN.
			if _, err := s.terminateIf(ctx, id, api.EndReasonADMIN, func(x *store.Session, _ time.Time) bool {
				return (x.Phase == store.PhaseReady || x.Phase == store.PhaseExpiring) && x.ReadyAt != nil &&
					x.ReadyAt.Before(listedAt)
			}); err != nil {
				s.log.Warn("kết thúc phiên mất container", "session", id, "err", err)
			}
		}
	}
}
