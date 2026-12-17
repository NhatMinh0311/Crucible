package httpapi

import (
	"context"
	"errors"
	"net/http"
	"strconv"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/auth"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/settings"
)

var errSettingOutOfRange = func(detail string) *problem.Error {
	return problem.New(http.StatusUnprocessableEntity, "SETTING_OUT_OF_RANGE", detail)
}

// requireAdmin: ba operation tham số chỉ cho vai trò ADMIN (AC-P1.1); trả mã người dùng để ghi người sửa.
func requireAdmin(ctx context.Context) (auth.Principal, error) {
	p, err := principal(ctx)
	if err != nil {
		return p, err
	}
	if !p.HasRole(auth.RoleAdmin) {
		return p, problem.ErrForbidden
	}
	return p, nil
}

// decimal đổi số float32 của mã sinh (hợp đồng `type: number`) sang float64 theo dạng thập phân ngắn nhất, để 0.95
// được lưu đúng 0.95 thay vì 0.949999988.
func decimal(f float32) float64 {
	v, _ := strconv.ParseFloat(strconv.FormatFloat(float64(f), 'g', -1, 32), 64)
	return v
}

func toAPISetting(st settings.Setting) api.Setting {
	if st.UpdatedAt != nil {
		at := st.UpdatedAt.UTC()
		st.UpdatedAt = &at
	}
	return api.Setting{Key: api.SettingKey(st.Key), Value: float32(st.Value), DefaultValue: float32(st.Default),
		Minimum: float32(st.Min), Maximum: float32(st.Max), Unit: api.SettingUnit(st.Unit), Description: st.Description,
		UpdatedAt: st.UpdatedAt, UpdatedBy: st.UpdatedBy}
}

func (s *Server) settingsStore() (*settings.Store, error) {
	if s.Settings == nil {
		return nil, problem.ErrNotImplemented
	}
	return s.Settings, nil
}

// ListSettings liệt kê tham số của M1 (spec 012 FR-001, AC-P1.1).
func (s *Server) ListSettings(ctx context.Context, _ api.ListSettingsRequestObject) (api.ListSettingsResponseObject, error) {
	if _, err := requireAdmin(ctx); err != nil {
		return nil, err
	}
	st, err := s.settingsStore()
	if err != nil {
		return nil, err
	}
	list, err := st.List(ctx)
	if err != nil {
		return nil, err
	}
	out := make([]api.Setting, 0, len(list))
	for _, x := range list {
		out = append(out, toAPISetting(x))
	}
	return api.ListSettings200JSONResponse{Items: out}, nil
}

// UpdateSetting sửa tham số (spec 012 FR-002, AC-P1.2, AC-P1.3).
func (s *Server) UpdateSetting(ctx context.Context, req api.UpdateSettingRequestObject) (api.UpdateSettingResponseObject, error) {
	p, err := requireAdmin(ctx)
	if err != nil {
		return nil, err
	}
	by, ok := p.UserID()
	if !ok {
		return nil, problem.ErrForbidden // người sửa phải là người dùng để ghi lịch sử (AC-P1.3)
	}
	st, err := s.settingsStore()
	if err != nil {
		return nil, err
	}
	out, err := st.Update(ctx, string(req.Key), decimal(req.Body.Value), by)
	var re *settings.RangeError
	switch {
	case errors.Is(err, settings.ErrUnknownKey):
		return nil, problem.ErrNotFound
	case errors.As(err, &re):
		return nil, errSettingOutOfRange(re.Detail)
	case err != nil:
		return nil, err
	}
	return api.UpdateSetting200JSONResponse(toAPISetting(out)), nil
}

// ListSettingChanges trả lịch sử sửa của một tham số, mới nhất trước (spec 012 FR-003, AC-P1.3).
func (s *Server) ListSettingChanges(ctx context.Context, req api.ListSettingChangesRequestObject) (api.ListSettingChangesResponseObject, error) {
	if _, err := requireAdmin(ctx); err != nil {
		return nil, err
	}
	st, err := s.settingsStore()
	if err != nil {
		return nil, err
	}
	page, size := 0, 20
	if req.Params.Page != nil {
		page = *req.Params.Page
	}
	if req.Params.Size != nil {
		size = *req.Params.Size
	}
	if page > 100000 { // tránh tràn page*size; lịch sử một khóa không có tới hàng triệu dòng
		page = 100000
	}
	changes, err := st.History(ctx, string(req.Key), page, size)
	if errors.Is(err, settings.ErrUnknownKey) {
		return nil, problem.ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	out := make([]api.SettingChange, 0, len(changes))
	for _, c := range changes {
		out = append(out, api.SettingChange{Key: api.SettingKey(c.Key), OldValue: float32(c.OldValue),
			NewValue: float32(c.NewValue), ChangedAt: c.ChangedAt.UTC(), ChangedBy: c.ChangedBy})
	}
	return api.ListSettingChanges200JSONResponse{Items: out}, nil
}
