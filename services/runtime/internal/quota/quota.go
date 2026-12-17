// Package quota hiện thực các operation tài khoản hạn mức (CR-MOD-M1 BR-M1.18, BR-M1.21; spec 006 US4). Kiểm tra hạn
// mức khi tạo phiên nằm ở gói session.
package quota

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Service đọc và ghi tài khoản hạn mức.
type Service struct {
	Store    *store.Store
	Sessions *session.Service
	// Now thay đồng hồ trong kiểm thử; mặc định time.Now.
	Now func() time.Time
}

func (s *Service) now() time.Time {
	if s.Now != nil {
		return s.Now()
	}
	return time.Now().UTC()
}

func errCeiling(detail string) error {
	return problem.New(http.StatusUnprocessableEntity, "QUOTA_CEILING_EXCEEDED", detail)
}

// Get đọc tài khoản kèm mức sử dụng (spec 006 FR-011).
func (s *Service) Get(ctx context.Context, ref string) (api.QuotaAccount, error) {
	a, err := store.GetQuotaAccount(ctx, s.Store.Pool, ref)
	if errors.Is(err, store.ErrNotFound) {
		return api.QuotaAccount{}, problem.ErrNotFound
	}
	if err != nil {
		return api.QuotaAccount{}, err
	}
	return s.view(ctx, s.Store.Pool, a)
}

// List liệt kê tài khoản theo tài khoản cha hoặc chỉ tài khoản gốc.
func (s *Service) List(ctx context.Context, f store.QuotaFilter) ([]api.QuotaAccount, error) {
	accounts, err := store.ListQuotaAccounts(ctx, s.Store.Pool, f)
	if err != nil {
		return nil, err
	}
	out := make([]api.QuotaAccount, 0, len(accounts))
	for _, a := range accounts {
		v, err := s.view(ctx, s.Store.Pool, a)
		if err != nil {
			return nil, err
		}
		out = append(out, v)
	}
	return out, nil
}

func (s *Service) view(ctx context.Context, q store.Querier, a *store.QuotaAccount) (api.QuotaAccount, error) {
	now := s.now()
	week := capacity.WeekStart(now)
	used, err := store.UsedMinutes(ctx, q, a.Ref, week)
	if err != nil {
		return api.QuotaAccount{}, err
	}
	root := a.ParentRef == nil
	active, err := store.ActiveSessionsOf(ctx, q, a.Ref, root)
	if err != nil {
		return api.QuotaAccount{}, err
	}
	out := api.QuotaAccount{QuotaAccountRef: a.Ref, ParentRef: a.ParentRef, WeeklyMinutes: a.WeeklyMinutes,
		MaxConcurrentSessions: a.MaxConcurrentSessions, UsedMinutesThisWeek: used, ActiveSessions: active, WeekStartsAt: week}
	if !root {
		return out, nil
	}
	children, allocated, err := store.ChildrenSummary(ctx, q, a.Ref, "")
	if err != nil {
		return api.QuotaAccount{}, err
	}
	if children > 0 {
		out.AllocatedWeeklyMinutes = &allocated
	}
	slotHours, err := store.UsedSlotHours(ctx, q, a.Ref, capacity.MonthStart(now))
	if err != nil {
		return api.QuotaAccount{}, err
	}
	budget := 0
	if a.MonthlyReservationSlotHours != nil {
		budget = *a.MonthlyReservationSlotHours
	}
	f := float32(slotHours)
	out.MonthlyReservationSlotHours, out.UsedReservationSlotHoursThisMonth = &budget, &f
	return out, nil
}

// claimable cho biết M3 được nhận tài khoản gốc a làm tài khoản con: tài khoản lớp do runtime-api tự tạo, chưa có
// đặt trước còn mở (đặt trước giữ root_ref là a; chuyển cha thì ngân sách của đặt trước mất).
func (s *Service) claimable(ctx context.Context, tx pgx.Tx, a *store.QuotaAccount) (bool, error) {
	if !a.AutoCreated || !strings.HasPrefix(a.Ref, "class:") {
		return false, nil
	}
	open, err := store.HasOpenReservations(ctx, tx, a.Ref, s.now())
	return !open, err
}

// Put tạo hoặc cập nhật tài khoản (BR-M1.18, BR-M1.21). admin: người gọi có vai trò ADMIN; nếu không, người gọi có
// scope runtime.quota.write và chỉ ghi được hạn mức của lớp: tài khoản có parentRef và không đang có tài khoản con.
func (s *Service) Put(ctx context.Context, ref string, body api.PutQuotaAccountJSONBody, admin bool) (api.QuotaAccount, error) {
	if body.ParentRef != nil && *body.ParentRef == ref {
		return api.QuotaAccount{}, problem.Validation("parentRef không được trùng tài khoản")
	}
	if body.ParentRef != nil && body.MonthlyReservationSlotHours != nil {
		return api.QuotaAccount{}, problem.Validation("monthlyReservationSlotHours chỉ đặt ở tài khoản không có cha")
	}
	if !admin && body.ParentRef == nil {
		return api.QuotaAccount{}, problem.New(http.StatusForbidden, "FORBIDDEN", "Trần hạn mức của giảng viên chỉ quản trị viên đặt được")
	}
	defaults := s.Sessions.QuotaDefaults(ctx)
	var out api.QuotaAccount
	err := s.Store.InTx(ctx, func(tx pgx.Tx) error {
		existing, err := store.LockQuotaAccount(ctx, tx, ref)
		if err != nil && !errors.Is(err, store.ErrNotFound) {
			return err
		}
		// BR-M1.21: tài khoản không có cha (trần của giảng viên, system:lab-ci) chỉ vai trò ADMIN ghi, kể cả khi yêu cầu
		// muốn chuyển nó thành tài khoản con. Ngoại lệ (quyết định 16/12/2026): tài khoản lớp `class:` do runtime-api tự
		// tạo khi phiên dùng lớp trước khi M3 tạo lớp (spec 006 FR-009) được M3 nhận làm tài khoản con, trừ khi đã có đặt
		// trước còn mở tính ngân sách vào nó.
		if !admin && existing != nil && existing.ParentRef == nil {
			ok, err := s.claimable(ctx, tx, existing)
			if err != nil {
				return err
			}
			if !ok {
				return problem.New(http.StatusForbidden, "FORBIDDEN", "Tài khoản không có tài khoản cha chỉ quản trị viên thay đổi được")
			}
		}
		children, allocated, err := store.ChildrenSummary(ctx, tx, ref, "")
		if err != nil {
			return err
		}
		acct := &store.QuotaAccount{Ref: ref, ParentRef: body.ParentRef, WeeklyMinutes: body.WeeklyMinutes,
			MaxConcurrentSessions: body.MaxConcurrentSessions, MonthlyReservationSlotHours: body.MonthlyReservationSlotHours}
		if body.ParentRef != nil {
			if children > 0 {
				if !admin {
					return problem.New(http.StatusForbidden, "FORBIDDEN", "Tài khoản đang có tài khoản con là trần của giảng viên")
				}
				return problem.Validation("Tài khoản đang có tài khoản con không thể có tài khoản cha")
			}
			if err := s.checkParent(ctx, tx, ref, *body.ParentRef, body.WeeklyMinutes, defaults); err != nil {
				return err
			}
		} else {
			if body.WeeklyMinutes < allocated {
				return errCeiling(fmt.Sprintf("Các lớp đã được chia %d phút, lớn hơn trần mới %d phút", allocated, body.WeeklyMinutes))
			}
			if existing == nil && acct.MonthlyReservationSlotHours == nil {
				acct.MonthlyReservationSlotHours = &defaults.MonthlyReservationSlotHours
			}
		}
		if err := store.UpsertQuotaAccount(ctx, tx, acct); err != nil {
			return err
		}
		saved, err := store.GetQuotaAccount(ctx, tx, ref)
		if err != nil {
			return err
		}
		out, err = s.view(ctx, tx, saved)
		return err
	})
	return out, err
}

// checkParent tạo tài khoản cha nếu chưa có, khóa dòng của nó và xét tổng weekly_minutes của các tài khoản con.
func (s *Service) checkParent(ctx context.Context, tx pgx.Tx, ref, parentRef string, weekly int, d store.QuotaDefaults) error {
	if err := store.EnsureQuotaAccount(ctx, tx, parentRef, d); err != nil {
		return err
	}
	parent, err := store.LockQuotaAccount(ctx, tx, parentRef)
	if err != nil {
		return err
	}
	if parent.ParentRef != nil {
		return problem.Validation(fmt.Sprintf("Tài khoản cha %s phải là tài khoản gốc", parentRef))
	}
	_, others, err := store.ChildrenSummary(ctx, tx, parentRef, ref)
	if err != nil {
		return err
	}
	if others+weekly > parent.WeeklyMinutes {
		return errCeiling(fmt.Sprintf("Trần của %s là %d phút, các lớp khác đã dùng %d phút, còn %d phút",
			parentRef, parent.WeeklyMinutes, others, parent.WeeklyMinutes-others))
	}
	return nil
}
