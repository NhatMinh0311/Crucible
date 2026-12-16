// Package trace truyền ngữ cảnh truy vết W3C Trace Context (header và thuộc tính sự kiện `traceparent`) và gắn
// `trace_id` vào log JSON (ADR-0012, CR-DOC-02 Q10).
package trace

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"log/slog"
	"net/http"
	"strings"
)

// Context là phần traceparent dùng chung trong một dịch vụ: mã truy vết, mã span hiện tại, cờ.
type Context struct {
	TraceID string
	SpanID  string
	Flags   string
}

// Header là tên header và thuộc tính CloudEvents mang ngữ cảnh truy vết.
const Header = "traceparent"

func isHex(s string, n int) bool {
	if len(s) != n || strings.Trim(s, "0") == "" {
		return false
	}
	_, err := hex.DecodeString(s)
	return err == nil && strings.ToLower(s) == s
}

// Parse đọc traceparent dạng `00-<32 hex>-<16 hex>-<2 hex>`; giá trị sai định dạng hoặc toàn số 0 bị bỏ.
func Parse(v string) (Context, bool) {
	p := strings.Split(strings.TrimSpace(v), "-")
	if len(p) != 4 || p[0] != "00" || !isHex(p[1], 32) || !isHex(p[2], 16) || len(p[3]) != 2 {
		return Context{}, false
	}
	if _, err := hex.DecodeString(p[3]); err != nil {
		return Context{}, false
	}
	return Context{TraceID: p[1], SpanID: p[2], Flags: p[3]}, true
}

func random(n int) string {
	b := make([]byte, n)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

// New tạo ngữ cảnh truy vết mới cho thao tác không có traceparent từ bên gọi.
func New() Context { return Context{TraceID: random(16), SpanID: random(8), Flags: "01"} }

// Child giữ mã truy vết, tạo mã span mới cho phần việc của dịch vụ này.
func (c Context) Child() Context {
	return Context{TraceID: c.TraceID, SpanID: random(8), Flags: c.Flags}
}

// String trả giá trị traceparent.
func (c Context) String() string { return "00-" + c.TraceID + "-" + c.SpanID + "-" + c.Flags }

type ctxKey struct{}

// With gắn ngữ cảnh truy vết vào ctx.
func With(ctx context.Context, c Context) context.Context { return context.WithValue(ctx, ctxKey{}, c) }

// From đọc ngữ cảnh truy vết từ ctx.
func From(ctx context.Context) (Context, bool) {
	c, ok := ctx.Value(ctxKey{}).(Context)
	return c, ok
}

// ID trả mã truy vết của ctx, rỗng khi không có.
func ID(ctx context.Context) string {
	c, _ := From(ctx)
	return c.TraceID
}

// FromHeader tạo ngữ cảnh con từ traceparent của bên gọi, hoặc ngữ cảnh mới khi không có hay sai định dạng.
func FromHeader(v string) Context {
	if c, ok := Parse(v); ok {
		return c.Child()
	}
	return New()
}

// Middleware đọc header traceparent của yêu cầu và gắn ngữ cảnh truy vết vào context.
func Middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		next.ServeHTTP(w, r.WithContext(With(r.Context(), FromHeader(r.Header.Get(Header)))))
	})
}

// LogHandler thêm thuộc tính trace_id vào bản ghi log khi context có ngữ cảnh truy vết (các hàm log có Context).
type LogHandler struct{ slog.Handler }

// Handle ghi bản ghi kèm trace_id.
func (h LogHandler) Handle(ctx context.Context, r slog.Record) error {
	if id := ID(ctx); id != "" {
		r.AddAttrs(slog.String("trace_id", id))
	}
	return h.Handler.Handle(ctx, r)
}

// WithAttrs giữ lớp bọc khi thêm thuộc tính.
func (h LogHandler) WithAttrs(a []slog.Attr) slog.Handler { return LogHandler{h.Handler.WithAttrs(a)} }

// WithGroup giữ lớp bọc khi mở nhóm.
func (h LogHandler) WithGroup(n string) slog.Handler { return LogHandler{h.Handler.WithGroup(n)} }
