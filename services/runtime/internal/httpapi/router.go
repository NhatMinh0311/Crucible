// Package httpapi nối API sinh từ hợp đồng với tầng nghiệp vụ: định tuyến, kiểm tra yêu cầu theo lược đồ, xác thực,
// chuyển lỗi sang RFC 9457.
package httpapi

//go:generate python3 -I gen_unimplemented.py

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"strings"

	"github.com/getkin/kin-openapi/openapi3filter"
	"github.com/getkin/kin-openapi/routers"
	middleware "github.com/oapi-codegen/nethttp-middleware"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/trace"
)

// Options cấu hình bộ định tuyến.
type Options struct {
	// Authenticate bọc các operation của API; xác thực token và gắn người gọi vào context.
	Authenticate func(http.Handler) http.Handler
	// Terminal phục vụ WebSocket tại /v1/terminal; xác thực bằng vé nên đứng ngoài Authenticate.
	Terminal http.Handler
	Log      *slog.Logger
}

// NewHandler trả http.Handler của runtime-api.
// decodePath bỏ phần mã hóa phần trăm không cần thiết của đường dẫn trước khi định tuyến và kiểm tra theo hợp đồng.
// Trình duyệt (openapi-fetch dùng encodeURIComponent) gửi `demo:x` thành `demo%3Ax`; kin-openapi so chuỗi chưa giải mã
// với mẫu `Ref` nên trả 400. `%2F` (dấu / đã mã hóa) được giữ để không đổi cách định tuyến.
func decodePath(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.RawPath != "" && !strings.Contains(strings.ToLower(r.URL.RawPath), "%2f") {
			u := *r.URL
			u.RawPath = ""
			r2 := r.Clone(r.Context())
			r2.URL = &u
			r = r2
		}
		next.ServeHTTP(w, r)
	})
}

func NewHandler(server api.StrictServerInterface, opts Options) (http.Handler, error) {
	spec, err := api.GetSpec()
	if err != nil {
		return nil, fmt.Errorf("nạp hợp đồng: %w", err)
	}
	allowed := newAllowIndex(spec)
	validate := middleware.OapiRequestValidatorWithOptions(spec, &middleware.Options{
		DoNotValidateServers: true,
		Options: openapi3filter.Options{
			// Xác thực do Authenticate đảm nhiệm; bộ kiểm tra chỉ kiểm tra cú pháp và lược đồ.
			AuthenticationFunc: openapi3filter.NoopAuthenticationFunc,
		},
		ErrorHandlerWithOpts: func(_ context.Context, err error, w http.ResponseWriter, r *http.Request, o middleware.ErrorHandlerOpts) {
			if errors.Is(err, routers.ErrMethodNotAllowed) {
				w.Header().Set("Allow", allowed.methods(r.URL.Path))
				problem.Write(w, r, problem.New(http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Phương thức không có ở đường dẫn này"))
				return
			}
			if tooLarge(err) {
				problem.Write(w, r, problem.ErrPayloadTooLarge)
				return
			}
			if o.StatusCode == http.StatusNotFound || o.MatchedRoute == nil {
				problem.Write(w, r, problem.ErrNotFound)
				return
			}
			problem.Write(w, r, problem.Validation(err.Error()))
		},
	})

	log := opts.Log
	if log == nil {
		log = slog.Default()
	}
	writeErr := func(w http.ResponseWriter, r *http.Request, err error) {
		var p *problem.Error
		if !errors.As(err, &p) {
			log.ErrorContext(r.Context(), "lỗi xử lý yêu cầu", "method", r.Method, "path", r.URL.Path, "err", err)
		}
		problem.Write(w, r, err)
	}
	apiHandler := api.HandlerWithOptions(
		api.NewStrictHandlerWithOptions(server, []api.StrictMiddlewareFunc{operation}, api.StrictHTTPServerOptions{
			RequestErrorHandlerFunc:  badRequest,
			ResponseErrorHandlerFunc: writeErr,
		}),
		api.StdHTTPServerOptions{ErrorHandlerFunc: badRequest},
	)

	var protected http.Handler = normalizeJSON(validate(apiHandler))
	if opts.Authenticate != nil {
		protected = opts.Authenticate(protected)
	}

	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		_, _ = w.Write([]byte("ok\n"))
	})
	if opts.Terminal != nil {
		mux.Handle("GET /v1/terminal", opts.Terminal)
	}
	// Tải bản ghi theo đường dẫn có chữ ký: qua bộ kiểm tra yêu cầu nhưng không qua xác thực bằng token (spec 009 FR-007).
	mux.Handle("GET /v1/recordings/{sessionId}", normalizeJSON(validate(apiHandler)))
	mux.Handle("/", protected)
	return trace.Middleware(metrics.HTTP(decodePath(mux))), nil
}

// operation ghi operationId của hợp đồng cho chỉ số crucible_http_requests_total.
func operation(f api.StrictHandlerFunc, operationID string) api.StrictHandlerFunc {
	return func(ctx context.Context, w http.ResponseWriter, r *http.Request, req any) (any, error) {
		// Mã sinh truyền tên hàm Go (GetSession); operationId của hợp đồng viết thường chữ đầu (getSession).
		metrics.SetOperation(ctx, strings.ToLower(operationID[:1])+operationID[1:])
		return f(ctx, w, r, req)
	}
}

// badRequest trả 413 khi thân yêu cầu vượt giới hạn, 400 VALIDATION_FAILED với lỗi đọc yêu cầu khác.
func badRequest(w http.ResponseWriter, r *http.Request, err error) {
	if tooLarge(err) {
		problem.Write(w, r, problem.ErrPayloadTooLarge)
		return
	}
	problem.Write(w, r, problem.Validation(err.Error()))
}

// tooLarge cho biết lỗi đến từ thân yêu cầu vượt giới hạn của http.MaxBytesReader.
func tooLarge(err error) bool {
	var mb *http.MaxBytesError
	return errors.As(err, &mb)
}
