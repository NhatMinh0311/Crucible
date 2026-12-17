package httpapi

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/auth"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// GetRecording trả đường dẫn tải bản ghi có chữ ký, hết hạn sau 5 phút (spec 009 FR-006). Bản ghi chỉ có sau khi phiên
// kết thúc; phiên đang chạy, chưa có bản ghi hoặc bản ghi đã xóa theo thời hạn giữ trả 404.
func (s *Server) GetRecording(ctx context.Context, req api.GetRecordingRequestObject) (api.GetRecordingResponseObject, error) {
	p, err := principal(ctx)
	if err != nil {
		return nil, err
	}
	if !p.HasScope(auth.ScopeRecordingsRead) {
		if !p.HasRole(auth.RoleAdmin) {
			return nil, problem.ErrForbidden
		}
		// ADMIN đọc bản ghi trên SCR-40: ghi nhật ký kèm người đọc (spec 015 FR-006).
		slog.InfoContext(ctx, "quản trị viên đọc bản ghi phiên", "session", req.SessionId, "sub", p.Subject)
	}
	if s.Recordings == nil || s.Signer == nil {
		return nil, problem.ErrNotFound
	}
	row, err := store.GetRecording(ctx, s.Recordings.Store.Pool, req.SessionId)
	if errors.Is(err, store.ErrNotFound) {
		return nil, problem.ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	if row.FinishedAt == nil || row.DeletedAt != nil || row.DurationSeconds == nil {
		return nil, problem.ErrNotFound
	}
	url, exp := s.Signer.URL(req.SessionId, time.Now())
	return api.GetRecording200JSONResponse{Url: url, ExpiresAt: exp.UTC(), DurationSeconds: *row.DurationSeconds}, nil
}

// asciicastResponse trả bản ghi theo luồng, kèm header không lưu đệm, không đoán kiểu và tải về như tệp: bản ghi chứa
// đầu ra do học viên điều khiển và được phục vụ cùng origin với giao diện (review PR #80).
type asciicastResponse struct {
	body io.ReadCloser
	name string
}

func (r asciicastResponse) VisitDownloadRecordingResponse(w http.ResponseWriter) error {
	defer r.body.Close()
	h := w.Header()
	h.Set("Content-Type", "application/x-asciicast")
	h.Set("Content-Disposition", `attachment; filename="`+r.name+`"`)
	h.Set("Cache-Control", "private, no-store")
	h.Set("Referrer-Policy", "no-referrer")
	h.Set("X-Content-Type-Options", "nosniff")
	w.WriteHeader(http.StatusOK)
	_, err := io.Copy(w, r.body)
	return err
}

// DownloadRecording phục vụ bản ghi theo đường dẫn có chữ ký, không cần token (spec 009 FR-007). Chữ ký được kiểm trước
// khi tra bản ghi để không dò được phiên nào có bản ghi.
func (s *Server) DownloadRecording(ctx context.Context, req api.DownloadRecordingRequestObject) (api.DownloadRecordingResponseObject, error) {
	if s.Recordings == nil || s.Signer == nil {
		return nil, problem.ErrNotFound
	}
	if err := s.Signer.Verify(req.SessionId, req.Params.Expires, req.Params.Sig, time.Now()); err != nil {
		return nil, problem.New(http.StatusForbidden, "FORBIDDEN", "Đường dẫn hết hạn hoặc chữ ký sai")
	}
	body, _, err := s.Recordings.Open(ctx, req.SessionId)
	if errors.Is(err, store.ErrNotFound) {
		return nil, problem.ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	// Nhật ký mỗi lần tải (CR-DOC-05 T11); không ghi chữ ký.
	s.Recordings.Log.InfoContext(ctx, "tải bản ghi phiên", "session", req.SessionId)
	return asciicastResponse{body: body, name: req.SessionId.String() + ".cast"}, nil
}
