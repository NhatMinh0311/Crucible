package httpapi

import (
	"context"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// ListResourceViolations liệt kê lần phát hiện dùng CPU bất thường, mới nhất trước; chỉ ADMIN (AC-R5.3, spec 013 FR-005).
func (s *Server) ListResourceViolations(ctx context.Context, req api.ListResourceViolationsRequestObject) (api.ListResourceViolationsResponseObject, error) {
	if _, err := requireAdmin(ctx); err != nil {
		return nil, err
	}
	limit := 50
	if req.Params.Limit != nil {
		limit = *req.Params.Limit
	}
	list, err := store.ListViolations(ctx, s.Sessions.Store().Pool, store.ViolationFilter{OwnerUserID: req.Params.OwnerUserId,
		Since: req.Params.Since, Limit: limit})
	if err != nil {
		return nil, err
	}
	out := make([]api.ResourceViolation, 0, len(list))
	for _, v := range list {
		out = append(out, api.ResourceViolation{Id: v.ID, SessionId: v.SessionID, OwnerUserId: v.OwnerUserID,
			Priority: api.Priority(v.Priority), DetectedAt: v.DetectedAt.UTC(), CpuRatio: float32(v.CPURatio),
			Action: api.ResourceViolationAction(v.Action)})
	}
	return api.ListResourceViolations200JSONResponse{Items: out}, nil
}
