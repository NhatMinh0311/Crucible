// Package reservation hiện thực đặt trước tài nguyên cho kỳ thi và các operation sức chứa (CR-MOD-M1 mục 5.1;
// BR-M1.7, BR-M1.20, BR-M1.28, BR-M1.32; spec 006 US3, US5).
package reservation

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"math"
	"net/http"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Service đọc và ghi đặt trước, tính sức chứa.
type Service struct {
	Store               *store.Store
	Sessions            *session.Service
	Driver              driver.Driver
	ImagePrefixes       []string
	AllowedCapabilities []string
	Log                 *slog.Logger
	// Now thay đồng hồ trong kiểm thử; mặc định time.Now.
	Now func() time.Time

	pullOnce sync.Once
	pulls    chan struct{}
}

var (
	errClosed  = problem.New(http.StatusConflict, "RESERVATION_CLOSED", "Đặt trước đã hủy hoặc đã qua giờ kết thúc")
	errStarted = problem.New(http.StatusConflict, "RESERVATION_STARTED", "Đặt trước đã bắt đầu giữ chỗ, không đổi được khung giờ")
	errReuse   = problem.New(http.StatusUnprocessableEntity, "IDEMPOTENCY_KEY_REUSED", "Khóa lặp lại an toàn đã dùng cho nội dung khác hoặc đang được xử lý")
)

func errCapacity(profile string, required, available int) error {
	e := problem.New(http.StatusConflict, "CAPACITY_UNAVAILABLE",
		fmt.Sprintf("Cần %d chỗ %s, còn %d chỗ đặt trước được trong khung giờ", required, profile, available))
	e.Capacity = api.CapacityShortage{Profile: api.Profile(profile), RequiredSlots: required, AvailableSlots: available}
	return e
}

func errBudget(budget int, used, want float64) error {
	return problem.New(http.StatusPaymentRequired, "RESERVATION_BUDGET_EXHAUSTED",
		fmt.Sprintf("Ngân sách tháng %d chỗ × giờ, đã dùng %g, đặt trước cần %g", budget, used, want))
}

func (s *Service) now() time.Time {
	if s.Now != nil {
		return s.Now()
	}
	return time.Now().UTC()
}

func (s *Service) log() *slog.Logger {
	if s.Log != nil {
		return s.Log
	}
	return slog.Default()
}

// holds đọc lượng giữ của các đặt trước chưa hủy, trừ đặt trước except (khi đổi chính nó).
func (s *Service) holds(ctx context.Context, q store.Querier, except uuid.UUID) ([]capacity.Hold, error) {
	rs, err := store.ListOpenReservations(ctx, q, s.now())
	if err != nil {
		return nil, err
	}
	out := make([]capacity.Hold, 0, len(rs))
	for _, r := range rs {
		if r.ID == except {
			continue
		}
		out = append(out, capacity.Hold{From: r.HoldStart(), To: r.HoldEnd(), Bytes: int64(r.Slots) * r.SlotCost})
	}
	return out, nil
}

// reservable trả số chỗ của profile còn đặt trước được cho khung [startsAt − lead, endsAt) (BR-M1.7); lead là thời
// gian giữ chỗ của đặt trước đang xét: tham số hiện hành với đặt trước mới, giá trị đã chốt với đặt trước đã tạo.
func (s *Service) reservable(ctx context.Context, holds []capacity.Hold, profile string, startsAt, endsAt time.Time, lead time.Duration) int {
	vals := s.Sessions.Settings(ctx)
	cost := s.Sessions.Costs().Slot(profile)
	if cost <= 0 {
		return 0
	}
	free := capacity.Reservable(s.Sessions.Available(), vals.ReservationMaxCapacityRatio, holds, startsAt.Add(-lead), endsAt)
	return int(free / cost)
}

func (s *Service) validate(body api.ReservationCreate) error {
	for _, img := range body.WarmImages {
		if !slices.ContainsFunc(s.ImagePrefixes, func(p string) bool { return strings.HasPrefix(img, p) }) {
			return problem.New(http.StatusUnprocessableEntity, "ENVIRONMENT_NOT_ALLOWED",
				fmt.Sprintf("Image %s ngoài danh sách cho phép (SESSION_IMAGE_PREFIXES)", img))
		}
	}
	if body.WarmCapabilities != nil {
		for _, c := range *body.WarmCapabilities {
			if !slices.Contains(s.AllowedCapabilities, c) {
				return problem.New(http.StatusUnprocessableEntity, "ENVIRONMENT_NOT_ALLOWED",
					fmt.Sprintf("Capability %s không được cấp ở môi trường này (SESSION_ALLOWED_CAPABILITIES)", c))
			}
		}
	}
	if _, ok := s.Sessions.Costs().Profiles[string(body.Profile)]; !ok {
		return problem.New(http.StatusUnprocessableEntity, "ENVIRONMENT_NOT_ALLOWED", "Mức tài nguyên không tồn tại")
	}
	return s.validateWindow(body.StartsAt, body.EndsAt)
}

func (s *Service) validateWindow(start, end time.Time) error {
	if !start.Before(end) {
		return problem.Validation("startsAt phải trước endsAt")
	}
	if !start.After(s.now()) {
		return problem.Validation("startsAt phải ở tương lai")
	}
	return nil
}

// checkBudget khóa tài khoản gốc và kiểm tra ngân sách tháng: used (không gồm đặt trước đang xét) + want (BR-M1.20).
func checkBudget(ctx context.Context, tx pgx.Tx, root string, month time.Time, except uuid.UUID, want float64) error {
	acct, err := store.LockQuotaAccount(ctx, tx, root)
	if err != nil {
		return err
	}
	used, err := store.UsedSlotHoursExcept(ctx, tx, root, month, except)
	if err != nil {
		return err
	}
	budget := 0
	if acct.MonthlyReservationSlotHours != nil {
		budget = *acct.MonthlyReservationSlotHours
	}
	if used+want > float64(budget) {
		return errBudget(budget, used, want)
	}
	return nil
}

// Create tạo đặt trước (spec 006 FR-012, FR-013), có khóa lặp lại an toàn.
func (s *Service) Create(ctx context.Context, caller string, key uuid.UUID, body api.ReservationCreate) (api.Reservation, error) {
	raw, err := json.Marshal(body)
	if err != nil {
		return api.Reservation{}, err
	}
	hash := sha256.Sum256(raw)
	var out api.Reservation
	var created *store.Reservation
	err = s.Store.InTx(ctx, func(tx pgx.Tx) error {
		prev, err := store.ClaimIdempotencyKey(ctx, tx, caller, key, "createReservation", hash[:])
		if err != nil {
			return err
		}
		if prev != nil {
			if string(prev.RequestHash) != string(hash[:]) || prev.Status == nil {
				return errReuse
			}
			return json.Unmarshal(prev.Response, &out)
		}
		// Kiểm tra sau khi tra khóa: yêu cầu gửi lại sau khi giờ bắt đầu đã qua vẫn nhận phản hồi đã lưu.
		if err := s.validate(body); err != nil {
			return err
		}
		if err := store.LockCapacity(ctx, tx); err != nil {
			return err
		}
		if err := store.EnsureQuotaAccount(ctx, tx, body.QuotaAccountRef, s.Sessions.QuotaDefaults(ctx)); err != nil {
			return err
		}
		// Khóa tài khoản trước tài khoản gốc (checkBudget), cùng thứ tự với checkQuota và quota.Put: đọc không khóa rồi
		// InsertReservation lấy FOR KEY SHARE trên dòng này sau khi đã khóa tài khoản gốc làm deadlock với tạo phiên.
		acct, err := store.LockQuotaAccount(ctx, tx, body.QuotaAccountRef)
		if err != nil {
			return err
		}
		holds, err := s.holds(ctx, tx, uuid.Nil)
		if err != nil {
			return err
		}
		profile := string(body.Profile)
		lead := s.Sessions.Settings(ctx).ReservationLead
		if n := s.reservable(ctx, holds, profile, body.StartsAt, body.EndsAt, lead); n < body.Slots {
			return errCapacity(profile, body.Slots, n)
		}
		r := &store.Reservation{ID: uuid.New(), Ref: body.ReservationRef, QuotaAccountRef: acct.Ref, RootRef: acct.RootRef(),
			Profile: profile, Slots: body.Slots, SlotCost: s.Sessions.Costs().Slot(profile), StartsAt: body.StartsAt.UTC(),
			EndsAt: body.EndsAt.UTC(), SlotHours: capacity.SlotHours(body.Slots, body.StartsAt, body.EndsAt),
			BudgetMonth: capacity.MonthStart(body.StartsAt), PrepullImages: body.WarmImages, Capabilities: []string{},
			LeadMinutes: int(lead / time.Minute)}
		if body.WarmCapabilities != nil {
			r.Capabilities = *body.WarmCapabilities
		}
		if err := checkBudget(ctx, tx, r.RootRef, r.BudgetMonth, uuid.Nil, r.SlotHours); err != nil {
			return err
		}
		if err := store.InsertReservation(ctx, tx, r); err != nil {
			if errors.Is(err, store.ErrReservationRefTaken) {
				return problem.Validation(fmt.Sprintf("reservationRef %s đã có đặt trước chưa hủy", r.Ref))
			}
			return err
		}
		out = toAPI(r, 0)
		created = r
		return store.SaveIdempotentResponse(ctx, tx, caller, key, "createReservation", http.StatusCreated, out)
	})
	if err != nil {
		return api.Reservation{}, err
	}
	if created != nil {
		s.Sessions.Kick()
		s.prepull(created.PrepullImages)
	}
	return out, nil
}

// Get đọc đặt trước kèm số chỗ đang dùng.
func (s *Service) Get(ctx context.Context, id uuid.UUID) (api.Reservation, error) {
	r, err := store.GetReservation(ctx, s.Store.Pool, id)
	if errors.Is(err, store.ErrNotFound) {
		return api.Reservation{}, problem.ErrNotFound
	}
	if err != nil {
		return api.Reservation{}, err
	}
	inUse, err := store.SlotsInUse(ctx, s.Store.Pool, r.Ref)
	if err != nil {
		return api.Reservation{}, err
	}
	return toAPI(r, inUse), nil
}

// Resize đổi số chỗ và khung giờ trong một thao tác (BR-M1.28, BR-M1.32); bị từ chối thì không trường nào đổi.
func (s *Service) Resize(ctx context.Context, id uuid.UUID, body api.ResizeReservationJSONBody) (api.Reservation, error) {
	var out api.Reservation
	err := s.Store.InTx(ctx, func(tx pgx.Tx) error {
		if err := store.LockCapacity(ctx, tx); err != nil {
			return err
		}
		r, err := store.LockReservation(ctx, tx, id)
		if errors.Is(err, store.ErrNotFound) {
			return problem.ErrNotFound
		}
		if err != nil {
			return err
		}
		now := s.now()
		if r.CancelledAt != nil || !now.Before(r.HoldEnd()) {
			return errClosed
		}
		start, end, slots := r.StartsAt, r.EndsAt, r.Slots
		if body.StartsAt != nil {
			start = body.StartsAt.UTC()
		}
		if body.EndsAt != nil {
			end = body.EndsAt.UTC()
		}
		if body.Slots != nil {
			slots = *body.Slots
		}
		retimed := !start.Equal(r.StartsAt) || !end.Equal(r.EndsAt)
		if retimed {
			if !now.Before(r.HoldStart()) { // BR-M1.32: mốc của khung hiện tại theo thời gian giữ chỗ đã chốt
				return errStarted
			}
			if err := s.validateWindow(start, end); err != nil {
				return err
			}
		}
		inUse, err := store.SlotsInUse(ctx, tx, r.Ref)
		if err != nil {
			return err
		}
		if slots < inUse {
			return problem.New(http.StatusConflict, "RESERVATION_SLOTS_IN_USE",
				fmt.Sprintf("Đang có %d phiên dùng chỗ đặt trước, không giảm xuống %d", inUse, slots))
		}
		if retimed || slots > r.Slots {
			holds, err := s.holds(ctx, tx, r.ID)
			if err != nil {
				return err
			}
			if n := s.reservable(ctx, holds, r.Profile, start, end, time.Duration(r.LeadMinutes)*time.Minute); n < slots {
				return errCapacity(r.Profile, slots, n)
			}
		}
		// Trước giờ bắt đầu: tính lại theo khung và số chỗ mới, khung cũ được hoàn lại. Sau giờ bắt đầu: giảm không hoàn
		// lại, tăng tính thêm (BR-M1.20, BR-M1.28).
		hours := capacity.SlotHours(slots, start, end)
		month := capacity.MonthStart(start)
		if !now.Before(r.StartsAt) {
			hours = math.Max(r.SlotHours, hours)
		}
		if !month.Equal(capacity.MonthStart(r.StartsAt)) || hours > r.SlotHours {
			if err := checkBudget(ctx, tx, r.RootRef, month, r.ID, hours); err != nil {
				return err
			}
		}
		r.StartsAt, r.EndsAt, r.Slots, r.SlotHours, r.BudgetMonth = start, end, slots, hours, month
		if err := store.UpdateReservation(ctx, tx, r); err != nil {
			return err
		}
		out = toAPI(r, inUse)
		return nil
	})
	if err != nil {
		return api.Reservation{}, err
	}
	s.Sessions.Kick()
	return out, nil
}

// Cancel hủy đặt trước; phiên đang chạy không bị ảnh hưởng, gọi lại không lỗi.
func (s *Service) Cancel(ctx context.Context, id uuid.UUID) error {
	if _, err := store.GetReservation(ctx, s.Store.Pool, id); errors.Is(err, store.ErrNotFound) {
		return problem.ErrNotFound
	} else if err != nil {
		return err
	}
	if err := store.CancelReservation(ctx, s.Store.Pool, id, s.now()); err != nil {
		return err
	}
	s.Sessions.Kick()
	return nil
}

// CloseByRef kết thúc giữ chỗ của đặt trước khi kỳ thi đóng (learning.exam.closed); ngân sách không được hoàn lại.
func (s *Service) CloseByRef(ctx context.Context, q store.Querier, ref string, closedAt time.Time) error {
	n, err := store.CloseReservationByRef(ctx, q, ref, closedAt)
	if err == nil && n > 0 {
		s.Sessions.Kick()
	}
	return err
}

// Capacity trả sức chứa của profile trong khung [from, to) (spec 006 FR-016): availableSlots là sức chứa trừ chỗ đặt
// trước chồng lấn, tức phần dành cho phiên không thuộc đặt trước (M3 dùng để cảnh báo tải luyện tập, AC-L1.6).
func (s *Service) Capacity(ctx context.Context, profile string, from, to time.Time) (total, reserved, available int, err error) {
	cost := s.Sessions.Costs().Slot(profile)
	if !from.Before(to) {
		return 0, 0, 0, problem.Validation("from phải trước to")
	}
	holds, err := s.holds(ctx, s.Store.Pool, uuid.Nil)
	if err != nil {
		return 0, 0, 0, err
	}
	lead := s.Sessions.Settings(ctx).ReservationLead
	total = int(s.Sessions.Available() / cost)
	reserved = int(math.Ceil(float64(capacity.MaxOverlap(holds, from.Add(-lead), to)) / float64(cost)))
	available = max(0, total-reserved)
	return total, reserved, available, nil
}

// Windows tìm khung giờ còn đủ chỗ (spec 006 FR-017).
func (s *Service) Windows(ctx context.Context, p api.FindCapacityWindowsParams) ([]capacity.Window, error) {
	daily := func(v *string, def time.Duration) (time.Duration, error) {
		if v == nil {
			return def, nil
		}
		t, err := time.Parse("15:04", *v)
		if err != nil {
			return 0, problem.Validation("giờ hằng ngày phải có dạng HH:MM")
		}
		return time.Duration(t.Hour())*time.Hour + time.Duration(t.Minute())*time.Minute, nil
	}
	startOfDay, err := daily(p.DailyStart, 7*time.Hour)
	if err != nil {
		return nil, err
	}
	endOfDay, err := daily(p.DailyEnd, 21*time.Hour)
	if err != nil {
		return nil, err
	}
	limit := 3
	if p.Limit != nil {
		limit = *p.Limit
	}
	holds, err := s.holds(ctx, s.Store.Pool, uuid.Nil)
	if err != nil {
		return nil, err
	}
	q := capacity.WindowQuery{From: p.From, Duration: time.Duration(p.DurationMinutes) * time.Minute, Slots: p.Slots,
		DailyStart: startOfDay, DailyEnd: endOfDay, Limit: limit, Lead: s.Sessions.Settings(ctx).ReservationLead}
	return capacity.Windows(q, func(from, to time.Time) int {
		return s.reservable(ctx, holds, string(p.Profile), from.Add(q.Lead), to, q.Lead)
	}), nil
}

// Prepull kéo image lên máy phiên trong nền, tối đa hai image cùng lúc; lỗi chỉ ghi nhật ký (ADR-0007).
func (s *Service) prepull(images []string) {
	s.pullOnce.Do(func() { s.pulls = make(chan struct{}, 2) })
	for _, img := range images {
		go func() {
			s.pulls <- struct{}{}
			defer func() { <-s.pulls }()
			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
			defer cancel()
			if err := s.Driver.Pull(ctx, img); err != nil {
				s.log().Warn("kéo sẵn image", "image", img, "err", err)
			}
		}()
	}
}

// Prepull kéo sẵn các image (dùng khi nhận content.lab.published).
func (s *Service) Prepull(images ...string) { s.prepull(images) }

func toAPI(r *store.Reservation, inUse int) api.Reservation {
	return api.Reservation{Id: r.ID, ReservationRef: r.Ref, QuotaAccountRef: r.QuotaAccountRef, Profile: api.Profile(r.Profile),
		Slots: r.Slots, SlotsInUse: inUse, SlotHours: float32(r.SlotHours), StartsAt: r.StartsAt.UTC(), EndsAt: r.EndsAt.UTC()}
}

// Handlers trả bộ xử lý các sự kiện M1 nhận (CR-MOD-M1 mục 8).
func (s *Service) Handlers() map[string]events.Handler {
	return map[string]events.Handler{
		// Kéo sẵn image của bài lab vừa xuất bản (R06, ADR-0007); kéo chạy nền nên sự kiện xử lý xong ngay.
		events.LabPublished: func(_ context.Context, _ pgx.Tx, e events.Incoming) error {
			var data struct {
				Image string `json:"image"`
			}
			if err := json.Unmarshal(e.Data, &data); err != nil || data.Image == "" {
				s.log().Warn("content.lab.published thiếu image", "event", e.ID)
				return nil
			}
			if !slices.ContainsFunc(s.ImagePrefixes, func(p string) bool { return strings.HasPrefix(data.Image, p) }) {
				s.log().Warn("không kéo image ngoài danh sách cho phép", "image", data.Image)
				return nil
			}
			s.prepull([]string{data.Image})
			return nil
		},
		// Kỳ thi đóng: thôi giữ chỗ, ngân sách không hoàn lại (BR-M1.20).
		events.ExamClosed: func(ctx context.Context, tx pgx.Tx, e events.Incoming) error {
			var data struct {
				ReservationRef string    `json:"reservationRef"`
				ClosedAt       time.Time `json:"closedAt"`
			}
			if err := json.Unmarshal(e.Data, &data); err != nil || data.ReservationRef == "" {
				s.log().Warn("learning.exam.closed thiếu reservationRef", "event", e.ID)
				return nil
			}
			if data.ClosedAt.IsZero() {
				data.ClosedAt = e.Time
			}
			return s.CloseByRef(ctx, tx, data.ReservationRef, data.ClosedAt)
		},
	}
}

// List trả đặt trước chưa hủy có khung giờ giao với [from, to), kèm số chỗ đang dùng (spec 015 FR-002).
func (s *Service) List(ctx context.Context, from, to time.Time) ([]api.Reservation, error) {
	rows, err := store.ListReservationsBetween(ctx, s.Store.Pool, from, to)
	if err != nil {
		return nil, err
	}
	out := make([]api.Reservation, 0, len(rows))
	for _, r := range rows {
		inUse, err := store.SlotsInUse(ctx, s.Store.Pool, r.Ref)
		if err != nil {
			return nil, err
		}
		out = append(out, toAPI(r, inUse))
	}
	return out, nil
}
