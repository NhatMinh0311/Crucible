package httpapi

import (
	"context"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/auth"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// API cho trang quản trị SCR-40 (spec 015).

// ListSessions liệt kê phiên cho quản trị: chỉ ADMIN (FR-001).
func (s *Server) ListSessions(ctx context.Context, req api.ListSessionsRequestObject) (api.ListSessionsResponseObject, error) {
	if _, err := requireAdmin(ctx); err != nil {
		return nil, err
	}
	f := store.SessionFilter{Owner: req.Params.OwnerUserId}
	if req.Params.Phase != nil {
		for _, p := range *req.Params.Phase {
			f.Phases = append(f.Phases, string(p))
		}
	}
	if req.Params.Priority != nil {
		f.Priority = string(*req.Params.Priority)
	}
	sort := session.SortCreatedAt
	if req.Params.Sort != nil {
		sort = session.ListSort(*req.Params.Sort)
	}
	page, size := 0, 50
	if req.Params.Page != nil {
		page = *req.Params.Page
	}
	if req.Params.Size != nil {
		size = *req.Params.Size
	}
	items, total, err := s.Sessions.AdminList(ctx, f, sort, page, size)
	if err != nil {
		return nil, err
	}
	return api.ListSessions200JSONResponse{Items: items, Total: total}, nil
}

// maxReservationRange: khoảng thời gian tối đa của listReservations (FR-002).
const maxReservationRange = 92 * 24 * time.Hour

// ListReservations liệt kê đặt trước theo khoảng thời gian: ADMIN hoặc scope runtime.reservations.write (FR-002).
func (s *Server) ListReservations(ctx context.Context, req api.ListReservationsRequestObject) (api.ListReservationsResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeReservationsWrite); err != nil {
		return nil, err
	}
	from, to := req.Params.From, req.Params.To
	if !to.After(from) || to.Sub(from) > maxReservationRange {
		return nil, problem.Validation("to phải sau from và cách from không quá 92 ngày")
	}
	items, err := s.Reservations.List(ctx, from, to)
	if err != nil {
		return nil, err
	}
	return api.ListReservations200JSONResponse{Items: items}, nil
}

// GetLabStatus trả trạng thái máy phiên và sức chứa: chỉ ADMIN (FR-003).
func (s *Server) GetLabStatus(ctx context.Context, _ api.GetLabStatusRequestObject) (api.GetLabStatusResponseObject, error) {
	if _, err := requireAdmin(ctx); err != nil {
		return nil, err
	}
	st, err := s.Sessions.LabStatus(ctx)
	if err != nil {
		return nil, err
	}
	return api.GetLabStatus200JSONResponse(st), nil
}
