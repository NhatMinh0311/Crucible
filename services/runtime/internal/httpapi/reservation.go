package httpapi

import (
	"context"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/auth"
)

// CreateReservation đặt trước tài nguyên (scope runtime.reservations.write; BR-M1.7, BR-M1.20).
func (s *Server) CreateReservation(ctx context.Context, req api.CreateReservationRequestObject) (api.CreateReservationResponseObject, error) {
	p, err := requireScopeOrAdmin(ctx, auth.ScopeReservationsWrite)
	if err != nil {
		return nil, err
	}
	r, err := s.Reservations.Create(ctx, p.Subject, req.Params.IdempotencyKey, *req.Body)
	if err != nil {
		return nil, err
	}
	return api.CreateReservation201JSONResponse(r), nil
}

// GetReservation đọc đặt trước.
func (s *Server) GetReservation(ctx context.Context, req api.GetReservationRequestObject) (api.GetReservationResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeReservationsWrite); err != nil {
		return nil, err
	}
	r, err := s.Reservations.Get(ctx, req.ReservationId)
	if err != nil {
		return nil, err
	}
	return api.GetReservation200JSONResponse(r), nil
}

// ResizeReservation đổi số chỗ hoặc khung giờ (BR-M1.28, BR-M1.32).
func (s *Server) ResizeReservation(ctx context.Context, req api.ResizeReservationRequestObject) (api.ResizeReservationResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeReservationsWrite); err != nil {
		return nil, err
	}
	r, err := s.Reservations.Resize(ctx, req.ReservationId, api.ResizeReservationJSONBody(*req.Body))
	if err != nil {
		return nil, err
	}
	return api.ResizeReservation200JSONResponse(r), nil
}

// CancelReservation hủy đặt trước.
func (s *Server) CancelReservation(ctx context.Context, req api.CancelReservationRequestObject) (api.CancelReservationResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeReservationsWrite); err != nil {
		return nil, err
	}
	if err := s.Reservations.Cancel(ctx, req.ReservationId); err != nil {
		return nil, err
	}
	return api.CancelReservation204Response{}, nil
}

// GetCapacity trả sức chứa trong khung giờ (spec 006 FR-016).
func (s *Server) GetCapacity(ctx context.Context, req api.GetCapacityRequestObject) (api.GetCapacityResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeReservationsWrite); err != nil {
		return nil, err
	}
	total, reserved, available, err := s.Reservations.Capacity(ctx, string(req.Params.Profile), req.Params.From, req.Params.To)
	if err != nil {
		return nil, err
	}
	return api.GetCapacity200JSONResponse{Profile: req.Params.Profile, TotalSlots: total, ReservedSlots: reserved,
		AvailableSlots: available}, nil
}

// FindCapacityWindows gợi ý khung giờ còn đủ chỗ (AC-L2.1, spec 006 FR-017).
func (s *Server) FindCapacityWindows(ctx context.Context, req api.FindCapacityWindowsRequestObject) (api.FindCapacityWindowsResponseObject, error) {
	if _, err := requireScopeOrAdmin(ctx, auth.ScopeReservationsWrite); err != nil {
		return nil, err
	}
	ws, err := s.Reservations.Windows(ctx, req.Params)
	if err != nil {
		return nil, err
	}
	out := api.FindCapacityWindows200JSONResponse{}
	out.Windows = make([]struct {
		AvailableSlots int       `json:"availableSlots"`
		EndsAt         time.Time `json:"endsAt"`
		StartsAt       time.Time `json:"startsAt"`
	}, 0, len(ws))
	for _, w := range ws {
		out.Windows = append(out.Windows, struct {
			AvailableSlots int       `json:"availableSlots"`
			EndsAt         time.Time `json:"endsAt"`
			StartsAt       time.Time `json:"startsAt"`
		}{AvailableSlots: w.AvailableSlots, EndsAt: w.EndsAt.UTC(), StartsAt: w.StartsAt.UTC()})
	}
	return out, nil
}
