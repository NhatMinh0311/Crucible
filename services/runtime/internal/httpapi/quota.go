package httpapi

import (
	"context"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/auth"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// requireScopeOrAdmin cho qua người gọi có scope hoặc vai trò ADMIN (spec 006 FR-021).
func requireScopeOrAdmin(ctx context.Context, scope string) (auth.Principal, error) {
	p, err := principal(ctx)
	if err != nil {
		return p, err
	}
	if !p.HasScope(scope) && !p.HasRole(auth.RoleAdmin) {
		return p, problem.ErrForbidden
	}
	return p, nil
}

// ListQuotaAccounts liệt kê tài khoản hạn mức: ADMIN hoặc scope runtime.quota.write.
func (s *Server) ListQuotaAccounts(ctx context.Context, req api.ListQuotaAccountsRequestObject) (api.ListQuotaAccountsResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeQuotaWrite); err != nil {
		return nil, err
	}
	items, err := s.Quotas.List(ctx, store.QuotaFilter{ParentRef: req.Params.ParentRef,
		RootOnly: req.Params.RootOnly != nil && *req.Params.RootOnly})
	if err != nil {
		return nil, err
	}
	return api.ListQuotaAccounts200JSONResponse{Items: items}, nil
}

// GetQuotaAccount đọc tài khoản hạn mức và mức sử dụng.
func (s *Server) GetQuotaAccount(ctx context.Context, req api.GetQuotaAccountRequestObject) (api.GetQuotaAccountResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeQuotaWrite); err != nil {
		return nil, err
	}
	a, err := s.Quotas.Get(ctx, req.QuotaAccountRef)
	if err != nil {
		return nil, err
	}
	return api.GetQuotaAccount200JSONResponse(a), nil
}

// PutQuotaAccount tạo hoặc cập nhật hạn mức (BR-M1.18, BR-M1.21).
func (s *Server) PutQuotaAccount(ctx context.Context, req api.PutQuotaAccountRequestObject) (api.PutQuotaAccountResponseObject, error) {
	p, err := requireScopeOrAdmin(ctx, auth.ScopeQuotaWrite)
	if err != nil {
		return nil, err
	}
	a, err := s.Quotas.Put(ctx, req.QuotaAccountRef, api.PutQuotaAccountJSONBody(*req.Body), p.HasRole(auth.RoleAdmin))
	if err != nil {
		return nil, err
	}
	return api.PutQuotaAccount200JSONResponse(a), nil
}
