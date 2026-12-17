// Package session hiện thực vòng đời phiên và các quy tắc BR-M1.* thuộc phạm vi specs/001-runtime-docker. Tầng này
// không biết môi trường chạy ở đâu; mọi thao tác với môi trường đi qua driver.Driver.
package session

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"math"
	"net/http"
	"os"
	"slices"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/settings"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Mức tài nguyên (CR-DOC-04 mục 10).
var profiles = map[api.Profile]struct {
	memory int64
	cpus   int64
}{
	api.Small:  {memory: 256 << 20, cpus: 1},
	api.Medium: {memory: 512 << 20, cpus: 2},
}

// Các mốc thời gian của vòng đời (CR-MOD-M1 BR-M1.9, CR-DOC-02 mục 7.1).
const (
	expiringBefore   = 5 * time.Minute
	idleWarnBefore   = 2 * time.Minute
	ticketTTL        = 30 * time.Second
	checkMaxTimeout  = 15 * time.Second
	sampleInterval   = 15 * time.Second
	activityFlushGap = 30 * time.Second
	// sampleCallTimeout là thời hạn của một lời gọi lấy mẫu bộ nhớ tới máy phiên.
	sampleCallTimeout = 5 * time.Second
)

// Lỗi nghiệp vụ (CR-DOC-03 mục 3.4).
var (
	errSessionLimit     = problem.New(http.StatusConflict, "SESSION_LIMIT", "Học viên đã có phiên cùng loại đang hoạt động")
	errNotActive        = problem.New(http.StatusConflict, "SESSION_NOT_ACTIVE", "Thao tác yêu cầu phiên ở pha READY hoặc EXPIRING")
	errExecBusy         = problem.New(http.StatusConflict, "EXEC_BUSY", "Phiên đang chạy một lệnh khác")
	errIdempotencyReuse = problem.New(http.StatusUnprocessableEntity, "IDEMPOTENCY_KEY_REUSED", "Khóa lặp lại an toàn đã dùng cho nội dung khác hoặc đang được xử lý")
)

func errQuota(detail string) error {
	return problem.New(http.StatusPaymentRequired, "QUOTA_EXHAUSTED", detail)
}

// Notifier gửi khung trạng thái tới terminal đang mở của phiên.
type Notifier interface {
	Notify(sessionID uuid.UUID, frame any)
	CloseSession(sessionID uuid.UUID, reason string)
}

// Options cấu hình Service.
type Options struct {
	SetupTimeout        time.Duration
	ProvisionTimeout    time.Duration
	AllowedCapabilities []string
	ImagePrefixes       []string
	EventsSource        string
	// Costs: chi phí sandbox và có máy chủ gói hay không; Profiles được điền từ bảng mức tài nguyên khi để trống.
	Costs capacity.Costs
	// LabReservedMemory là bộ nhớ của máy phiên không dùng cho phiên (CR-MOD-M1 mục 5.1).
	LabReservedMemory int64
	// LabLostAfter: Docker Engine của máy phiên không phản hồi liên tục quá thời gian này thì coi là mất kết nối
	// (BR-M1.11); mặc định 45 giây.
	LabLostAfter time.Duration
	// SessionRuntime: runtime cách ly của container phiên, báo trong getLabStatus.
	SessionRuntime string
	// Settings là nguồn tham số nghiệp vụ; mặc định settings.Defaults.
	Settings settings.Source
	// Now thay đồng hồ trong kiểm thử; mặc định time.Now theo UTC.
	Now func() time.Time
}

// Service điều phối vòng đời phiên.
type Service struct {
	store    *store.Store
	drv      driver.Driver
	events   events.Writer
	log      *slog.Logger
	opts     Options
	notifier Notifier
	now      func() time.Time
	costs    capacity.Costs
	settings settings.Source
	kick     chan struct{}
	memTotal atomic.Int64
	// labUp: lần đọc bộ nhớ gần nhất của máy phiên thành công (crucible_lab_up).
	labUp atomic.Bool
	// labOKAt: lần đọc máy phiên thành công gần nhất (UnixNano); labLost: đang coi máy phiên mất kết nối (BR-M1.11).
	labOKAt     atomic.Int64
	labLost     atomic.Bool
	recovering  atomic.Bool
	reconciling atomic.Bool
	// lostPending: còn phiên LOST chờ dọn (đặt lúc mất kết nối và lúc khởi động), tách khỏi labLost để môi trường xóa lỗi
	// không khóa hàng đợi.
	lostPending atomic.Bool
	// labLostAt: thời điểm coi máy phiên mất kết nối (UnixNano), cho getLabStatus.
	labLostAt atomic.Int64
	ready     chan struct{}
	readyOne  sync.Once
	sampling  atomic.Bool

	mu         sync.Mutex
	provisions map[uuid.UUID]context.CancelFunc
	busy       map[uuid.UUID]bool
	activity   map[uuid.UUID]time.Time
	// cpu: chuỗi mẫu CPU và trạng thái cảnh báo của từng phiên (spec 013), giữ dưới sampleMu.
	sampleMu sync.Mutex
	cpu      map[uuid.UUID]*cpuState
	// live: mẫu tài nguyên gần nhất của từng phiên đang chạy cho listSessions (spec 015), giữ dưới liveMu để đọc không
	// phải chờ một lượt lấy mẫu.
	liveMu sync.Mutex
	live   map[uuid.UUID]liveStat
	wg     sync.WaitGroup
}

// New tạo Service.
func New(st *store.Store, drv driver.Driver, log *slog.Logger, opts Options) *Service {
	now := opts.Now
	if now == nil {
		now = func() time.Time { return time.Now().UTC() }
	}
	costs := opts.Costs
	if costs.Profiles == nil {
		costs.Profiles = map[string]int64{}
		for name, p := range profiles {
			costs.Profiles[string(name)] = p.memory
		}
	}
	src := opts.Settings
	if src == nil {
		src = settings.Defaults{}
	}
	return &Service{
		store: st, drv: drv, log: log, opts: opts, events: events.Writer{Source: opts.EventsSource},
		notifier: nopNotifier{}, now: now, costs: costs, settings: src, kick: make(chan struct{}, 1), ready: make(chan struct{}),
		provisions: map[uuid.UUID]context.CancelFunc{}, busy: map[uuid.UUID]bool{}, activity: map[uuid.UUID]time.Time{},
		cpu: map[uuid.UUID]*cpuState{}, live: map[uuid.UUID]liveStat{},
	}
}

// Store trả kho dữ liệu của dịch vụ, cho các operation chỉ đọc của httpapi.
func (s *Service) Store() *store.Store { return s.store }

// Ready đóng khi Run đã đối soát xong sau khởi động. Phiên PROVISIONING có trước thời điểm này bị coi là còn sót từ lần
// chạy trước và chuyển FAILED, nên mọi việc cấp phiên ngoài vòng Run phải chờ Ready.
func (s *Service) Ready() <-chan struct{} { return s.ready }

// SetNotifier gắn bộ phát khung trạng thái của terminal.
func (s *Service) SetNotifier(n Notifier) { s.notifier = n }

type nopNotifier struct{}

func (nopNotifier) Notify(uuid.UUID, any)          {}
func (nopNotifier) CloseSession(uuid.UUID, string) {}

// Get đọc phiên; trả problem.ErrNotFound khi không có.
func (s *Service) Get(ctx context.Context, id uuid.UUID) (*store.Session, error) {
	sess, err := store.GetSession(ctx, s.store.Pool, id)
	if errors.Is(err, store.ErrNotFound) {
		return nil, problem.ErrNotFound
	}
	return sess, err
}

// CreateResult là phản hồi của tạo phiên; Replayed khi trả lại phản hồi đã lưu theo khóa lặp lại an toàn.
type CreateResult struct {
	Session  api.Session
	Replayed bool
}

// validateEnvironment kiểm tra môi trường của yêu cầu tạo phiên theo cấu hình của bản cài đặt.
func (s *Service) validateEnvironment(env api.RenderedEnvironment) error {
	if _, ok := profiles[env.Profile]; !ok {
		return problem.New(http.StatusUnprocessableEntity, "ENVIRONMENT_NOT_ALLOWED", "Mức tài nguyên không tồn tại")
	}
	if !slices.ContainsFunc(s.opts.ImagePrefixes, func(p string) bool { return strings.HasPrefix(env.Image, p) }) {
		return problem.New(http.StatusUnprocessableEntity, "ENVIRONMENT_NOT_ALLOWED",
			fmt.Sprintf("Image %s ngoài danh sách cho phép (SESSION_IMAGE_PREFIXES)", env.Image))
	}
	if env.Capabilities != nil {
		for _, c := range *env.Capabilities {
			if !slices.Contains(s.opts.AllowedCapabilities, c) {
				return problem.New(http.StatusUnprocessableEntity, "ENVIRONMENT_NOT_ALLOWED",
					fmt.Sprintf("Capability %s không được cấp ở môi trường này (SESSION_ALLOWED_CAPABILITIES)", c))
			}
		}
	}
	if _, err := files(env); err != nil {
		return problem.Validation(err.Error())
	}
	return nil
}

// Create ghi phiên PENDING và báo vòng xếp hàng; môi trường được dựng khi phiên được cấp (AC-R1.1, BR-M1.1, BR-M1.26,
// CR-DOC-03 mục 3.3, CR-MOD-M1 mục 5.2).
func (s *Service) Create(ctx context.Context, caller string, key uuid.UUID, req api.SessionCreate) (CreateResult, error) {
	env := req.Environment
	body, err := json.Marshal(req)
	if err != nil {
		return CreateResult{}, err
	}
	hash := sha256.Sum256(body)
	envJSON, _ := json.Marshal(env)

	now := s.now()
	sess := &store.Session{
		ID: uuid.New(), OwnerUserID: req.OwnerUserId, Priority: string(req.Priority), Profile: string(env.Profile),
		Image: env.Image, QuotaAccountRef: req.QuotaAccountRef, ReservationRef: req.ReservationRef,
		RecordInput: req.RecordInput != nil && *req.RecordInput, Labels: map[string]string{}, Environment: envJSON,
		Phase: store.PhasePending, CreatedAt: now, TTLMinutes: env.TtlMinutes, IdleMinutes: env.IdleMinutes,
		MaxExtensionMinutes: env.MaxExtensionMinutes, MemoryLimitBytes: profiles[env.Profile].memory,
	}
	if req.Labels != nil {
		sess.Labels = *req.Labels
	}

	var result CreateResult
	err = s.store.InTx(ctx, func(tx pgx.Tx) error {
		prev, err := store.ClaimIdempotencyKey(ctx, tx, caller, key, "createSession", hash[:])
		if err != nil {
			return err
		}
		if prev != nil {
			if string(prev.RequestHash) != string(hash[:]) || prev.Status == nil {
				return errIdempotencyReuse
			}
			result.Replayed = true
			return json.Unmarshal(prev.Response, &result.Session)
		}
		// Kiểm tra sau khi tra khóa: gửi lại sau khi danh sách image, capability của bản cài đặt đổi vẫn nhận phản hồi đã
		// lưu (CR-DOC-03 mục 3.3, review PR #73).
		if err := s.validateEnvironment(env); err != nil {
			return err
		}
		if err := s.checkQuota(ctx, tx, sess); err != nil {
			return err
		}
		if err := store.InsertSession(ctx, tx, sess); err != nil {
			if errors.Is(err, store.ErrActiveSessionExists) {
				return errSessionLimit
			}
			return err
		}
		result.Session = ToAPI(sess)
		return store.SaveIdempotentResponse(ctx, tx, caller, key, "createSession", http.StatusAccepted, result.Session)
	})
	if err != nil {
		return CreateResult{}, err
	}
	if !result.Replayed {
		s.Kick()
	}
	return result, nil
}

// maxEnvironmentBytes là giới hạn tổng kích thước tệp và setup của RenderedEnvironment (hợp đồng runtime-api).
const maxEnvironmentBytes = 256 << 10

func files(env api.RenderedEnvironment) ([]driver.File, error) {
	total := 0
	if env.Setup != nil {
		total = len(*env.Setup)
	}
	if env.Files == nil {
		if total > maxEnvironmentBytes {
			return nil, fmt.Errorf("tổng kích thước tệp và setup %d byte vượt 256 KiB", total)
		}
		return nil, nil
	}
	for _, f := range *env.Files {
		total += len(f.Content)
	}
	if total > maxEnvironmentBytes {
		return nil, fmt.Errorf("tổng kích thước tệp và setup %d byte vượt 256 KiB", total)
	}
	out := make([]driver.File, 0, len(*env.Files))
	for _, f := range *env.Files {
		mode, err := strconv.ParseUint(f.Mode, 8, 32)
		if err != nil || mode > 0o7777 {
			return nil, fmt.Errorf("mode của tệp %s không hợp lệ: %q", f.Path, f.Mode)
		}
		out = append(out, driver.File{Path: f.Path, Content: f.Content, Mode: os.FileMode(mode)})
	}
	return out, nil
}

func (s *Service) startProvision(sess *store.Session) {
	ctx, cancel := context.WithTimeout(context.Background(), s.opts.ProvisionTimeout)
	s.mu.Lock()
	s.provisions[sess.ID] = cancel
	s.mu.Unlock()
	s.wg.Add(1)
	go func() {
		defer s.wg.Done()
		defer func() {
			cancel()
			s.mu.Lock()
			delete(s.provisions, sess.ID)
			s.mu.Unlock()
		}()
		s.provision(ctx, sess.ID)
	}()
}

func (s *Service) provision(ctx context.Context, id uuid.UUID) {
	log := s.log.With("session", id)
	var env api.RenderedEnvironment
	sess, err := s.transition(ctx, id, func(_ pgx.Tx, sess *store.Session) error {
		if sess.Phase != store.PhaseProvisioning {
			return errSkip
		}
		return json.Unmarshal(sess.Environment, &env)
	})
	if err != nil {
		if !errors.Is(err, errSkip) {
			log.Error("chuyển PROVISIONING", "err", err)
		}
		return
	}
	fs, _ := files(env)
	spec := driver.Spec{
		SessionID: id, Image: env.Image, MemoryBytes: sess.MemoryLimitBytes, NanoCPUs: profiles[env.Profile].cpus * 1e9,
		Network: string(env.Network), Files: fs, SetupTimeout: s.opts.SetupTimeout,
	}
	if env.Capabilities != nil {
		spec.Capabilities = *env.Capabilities
	}
	if env.Setup != nil {
		spec.Setup = *env.Setup
	}
	start := s.now()
	handle, perr := s.drv.Provision(ctx, spec)
	provisioned := s.now()

	cleanup := func() {
		if handle != "" {
			if err := s.drv.Destroy(context.Background(), handle); err != nil {
				log.Warn("xóa môi trường", "err", err)
			}
		}
	}
	if perr != nil {
		if ctx.Err() != nil && errors.Is(context.Cause(ctx), context.Canceled) {
			// Phiên đã được kết thúc trong lúc dựng (Terminate hủy ctx).
			cleanup()
			return
		}
		metrics.ProvisionFailed.WithLabelValues(sess.Priority).Inc()
		detail := "Lỗi hệ thống khi dựng môi trường"
		var pe *driver.ProvisionError
		switch {
		case errors.As(perr, &pe):
			detail = pe.Detail
		case errors.Is(perr, context.DeadlineExceeded):
			detail = fmt.Sprintf("Dựng môi trường quá %s", s.opts.ProvisionTimeout)
		default:
			log.Error("dựng môi trường", "err", perr)
		}
		s.failProvision(id, detail)
		cleanup()
		s.Kick()
		return
	}

	err = retry(func() error {
		_, err := s.transition(context.Background(), id, func(tx pgx.Tx, sess *store.Session) error {
			if sess.Phase != store.PhaseProvisioning {
				return errSkip
			}
			ready := s.now()
			expires := ready.Add(time.Duration(sess.TTLMinutes) * time.Minute)
			sess.Phase, sess.ReadyAt, sess.ExpiresAt, sess.LastActivityAt, sess.ContainerID = store.PhaseReady, &ready, &expires, &ready, &handle
			_, err := s.events.Write(context.Background(), tx, events.SessionReady, id.String(), map[string]any{
				"sessionId": id, "ownerUserId": sess.OwnerUserID, "readyAt": ready, "expiresAt": expires, "labels": sess.Labels,
			})
			return err
		})
		return err
	})
	if err != nil {
		if !errors.Is(err, errSkip) {
			// Không ghi được READY dù đã thử lại: chuyển FAILED để phiên không kẹt PROVISIONING, giữ chỗ và chặn
			// học viên (review M1, SES-S2).
			log.Error("ghi READY", "err", err)
			metrics.ProvisionFailed.WithLabelValues(sess.Priority).Inc()
			s.failProvision(id, "Lỗi hệ thống khi ghi trạng thái phiên")
			s.Kick()
		}
		cleanup()
		return
	}
	metrics.SessionReady.WithLabelValues(sess.Priority).Observe(provisioned.Sub(admittedAt(sess, start)).Seconds())
	log.Info("phiên sẵn sàng", "provisionMs", s.now().Sub(start).Milliseconds())
}

// retry chạy fn tối đa ba lần, cách nhau 200 ms, 1 s; errSkip và lỗi nghiệp vụ không thử lại.
func retry(fn func() error) error {
	var err error
	for i, wait := range []time.Duration{0, 200 * time.Millisecond, time.Second} {
		if i > 0 {
			time.Sleep(wait)
		}
		if err = fn(); err == nil || errors.Is(err, errSkip) {
			return err
		}
	}
	return err
}

// failProvision chuyển phiên đang PROVISIONING sang FAILED với lý do PROVISION_FAILED, ghi sổ giờ máy và sự kiện; thử
// lại khi lỗi ghi CSDL. Tick dọn phiên còn kẹt nếu mọi lần thử đều lỗi.
func (s *Service) failProvision(id uuid.UUID, detail string) {
	err := retry(func() error {
		_, err := s.transition(context.Background(), id, func(tx pgx.Tx, sess *store.Session) error {
			if sess.Phase != store.PhaseProvisioning {
				return errSkip
			}
			reason := string(api.EndReasonPROVISIONFAILED)
			sess.Phase, sess.EndReason, sess.FailureDetail = store.PhaseFailed, &reason, &detail
			ended := s.now()
			sess.EndedAt = &ended
			if err := s.finish(context.Background(), tx, sess); err != nil {
				return err
			}
			_, err := s.events.Write(context.Background(), tx, events.SessionFailed, id.String(), map[string]any{
				"sessionId": id, "endReason": reason, "detail": detail, "labels": sess.Labels,
			})
			return err
		})
		return err
	})
	if err != nil && !errors.Is(err, errSkip) {
		s.log.Error("ghi FAILED", "session", id, "err", err)
	}
}

var errSkip = errors.New("bỏ qua: pha đã thay đổi")

// QuotaDefaults trả giá trị quota.default* hiện hành.
func (s *Service) QuotaDefaults(ctx context.Context) store.QuotaDefaults {
	v := s.settings.Get(ctx)
	return store.QuotaDefaults{WeeklyMinutes: v.QuotaDefaultWeeklyMinutes, MaxConcurrentSessions: v.QuotaDefaultMaxConcurrent,
		MonthlyReservationSlotHours: v.QuotaDefaultReservationSlotHrs}
}

// checkQuota tạo tài khoản nếu chưa có, khóa tài khoản rồi tài khoản gốc, xét hạn mức của phiên PRACTICE (BR-M1.2, BR-M1.19).
// Phiên EXAM không bị kiểm tra giờ máy; phiên LAB_CI chỉ được ghi sổ.
func (s *Service) checkQuota(ctx context.Context, tx pgx.Tx, sess *store.Session) error {
	if err := store.EnsureQuotaAccount(ctx, tx, sess.QuotaAccountRef, s.QuotaDefaults(ctx)); err != nil {
		return err
	}
	// Khóa tài khoản rồi tới tài khoản gốc, cùng thứ tự con trước cha với putQuotaAccount: đọc parent_ref không khóa thì
	// một lần chuyển tài khoản sang cha khác chen vào làm phép kiểm tra dùng tài khoản gốc cũ (review M1).
	acct, err := store.LockQuotaAccount(ctx, tx, sess.QuotaAccountRef)
	if err != nil {
		return err
	}
	root := acct
	if acct.ParentRef != nil {
		if root, err = store.LockQuotaAccount(ctx, tx, *acct.ParentRef); err != nil {
			return err
		}
	}
	if sess.Priority != string(api.PRACTICE) {
		return nil
	}
	room, err := quotaRoom(ctx, tx, acct, sess.CreatedAt)
	if err != nil {
		return err
	}
	if room.left() < minTTLMinutes {
		return errQuota(room.message(acct.Ref))
	}
	// Cắt thời hạn về phần còn lại của trần: phiên không thể dùng quá số phút tài khoản còn (#113).
	sess.TTLMinutes = min(sess.TTLMinutes, room.left())
	own, err := store.ActiveSessionsOf(ctx, tx, acct.Ref, false)
	if err != nil {
		return err
	}
	if own >= acct.MaxConcurrentSessions {
		return errQuota(fmt.Sprintf("Tài khoản %s đã có %d/%d phiên đồng thời", acct.Ref, own, acct.MaxConcurrentSessions))
	}
	total, err := store.ActiveSessionsOf(ctx, tx, root.Ref, true)
	if err != nil {
		return err
	}
	if total >= root.MaxConcurrentSessions {
		return errQuota(fmt.Sprintf("Các lớp của %s đã có %d/%d phiên đồng thời", root.Ref, total, root.MaxConcurrentSessions))
	}
	return nil
}

// minTTLMinutes, minExtensionMinutes là giá trị nhỏ nhất của thời hạn và số phút gia hạn theo hợp đồng runtime-api.
const (
	minTTLMinutes       = 10
	minExtensionMinutes = 5
)

// quotaUse là trạng thái trần giờ máy của một tài khoản trong tuần: đã ghi sổ, đang giữ cho phiên PRACTICE chưa kết thúc
// và trần dành cho chính tài khoản.
type quotaUse struct{ used, held, limit int }

func (q quotaUse) left() int { return max(0, q.limit-q.used-q.held) }

func (q quotaUse) message(ref string) string {
	return fmt.Sprintf("Tài khoản %s đã dùng %d và đang giữ %d trên %d phút giờ máy của tuần dành cho chính nó",
		ref, q.used, q.held, q.limit)
}

// quotaRoom tính trạng thái trần giờ máy của tài khoản đã khóa (BR-M1.2, #113). BR-M1.18: tài khoản gốc chỉ tự dùng phần
// trần chưa chia cho tài khoản con, để tổng tiêu thụ của giảng viên và các lớp không vượt trần (quyết định 16/12/2026).
func quotaRoom(ctx context.Context, tx pgx.Tx, acct *store.QuotaAccount, at time.Time) (quotaUse, error) {
	var q quotaUse
	var err error
	if q.used, err = store.UsedMinutes(ctx, tx, acct.Ref, capacity.WeekStart(at)); err != nil {
		return q, err
	}
	if q.held, err = store.HeldMinutes(ctx, tx, acct.Ref); err != nil {
		return q, err
	}
	q.limit = acct.WeeklyMinutes
	if acct.ParentRef == nil {
		_, allocated, err := store.ChildrenSummary(ctx, tx, acct.Ref, "")
		if err != nil {
			return q, err
		}
		q.limit = max(0, acct.WeeklyMinutes-allocated)
	}
	return q, nil
}

// finish ghi sổ giờ máy trong transaction chuyển phiên sang pha kết thúc (BR-M1.3): số phút làm tròn lên từ readyAt
// tới endedAt, 0 nếu chưa từng sẵn sàng, tính vào tuần chứa endedAt.
func (s *Service) finish(ctx context.Context, tx pgx.Tx, sess *store.Session) error {
	ended := s.now()
	if sess.EndedAt != nil {
		ended = *sess.EndedAt
	}
	used := 0
	if sess.ReadyAt != nil {
		// Chốt phòng hờ: các đường kết thúc phiên đã cắt endedAt về expiresAt, phép min bảo đảm sổ không vượt phần đã giữ
		// chỗ (thời hạn cộng gia hạn) kể cả khi một đường kết thúc mới quên cắt (#113).
		used = min(capacity.UsedMinutes(*sess.ReadyAt, ended), sess.TTLMinutes+sess.ExtensionMinutes)
	}
	if err := store.EnsureQuotaAccount(ctx, tx, sess.QuotaAccountRef, s.QuotaDefaults(ctx)); err != nil {
		return err
	}
	return store.InsertLedger(ctx, tx, sess.QuotaAccountRef, sess.ID, capacity.WeekStart(ended), used, sess.Priority)
}

// transition khóa dòng phiên, áp fn rồi ghi lại trong cùng transaction.
func (s *Service) transition(ctx context.Context, id uuid.UUID, fn func(pgx.Tx, *store.Session) error) (*store.Session, error) {
	var out *store.Session
	err := s.store.InTx(ctx, func(tx pgx.Tx) error {
		sess, err := store.LockSession(ctx, tx, id)
		if err != nil {
			return err
		}
		if err := fn(tx, sess); err != nil {
			return err
		}
		out = sess
		return store.UpdateSession(ctx, tx, sess)
	})
	return out, err
}

// Terminate kết thúc phiên; phiên đã kết thúc trả trạng thái hiện tại (idempotent).
func (s *Service) Terminate(ctx context.Context, id uuid.UUID, reason api.EndReason) (*store.Session, error) {
	return s.terminateIf(ctx, id, reason, nil)
}

// terminateIf kết thúc phiên khi guard (xét trên dòng đã khóa) đúng; guard nil là luôn kết thúc. Vòng Tick dùng guard
// để xét lại hết hạn, không hoạt động trên dữ liệu mới nhất: gia hạn hoặc hoạt động chen vào giữa lượt Tick không làm
// phiên bị kết thúc nhầm (review M1, SES-S1).
func (s *Service) terminateIf(ctx context.Context, id uuid.UUID, reason api.EndReason, guard func(*store.Session, time.Time) bool) (*store.Session, error) {
	sess, err := s.transition(ctx, id, func(tx pgx.Tx, sess *store.Session) error {
		if !store.Active(sess.Phase) {
			return errSkip
		}
		now := s.now()
		if guard != nil && !guard(sess, now) {
			return errSkip
		}
		r := string(reason)
		// Phiên đã quá giờ hết hạn kết thúc tại giờ hết hạn, với mọi lý do (Tick xử lý trễ, đối soát sau khi runtime-api
		// ngừng chạy, container chết sau giờ hết hạn), để sổ giờ máy không tính thừa (review M1, SES-M1).
		end := now
		if sess.ExpiresAt != nil && sess.ExpiresAt.Before(now) {
			end = *sess.ExpiresAt
		}
		sess.Phase, sess.EndReason, sess.EndedAt = store.PhaseTerminated, &r, &end
		used := 0
		if sess.ReadyAt != nil {
			used = int(math.Ceil(end.Sub(*sess.ReadyAt).Minutes()))
		}
		sess.UsedMinutes = &used
		if reason == api.EndReasonOUTOFMEMORY {
			sess.OOMKilled = true
		}
		if err := s.finish(ctx, tx, sess); err != nil {
			return err
		}
		data := map[string]any{"sessionId": id, "endReason": r, "endedAt": end, "usedMinutes": used, "labels": sess.Labels}
		if sess.ReadyAt != nil {
			data["resourceUsage"] = usage(sess)
		}
		_, err := s.events.Write(ctx, tx, events.SessionTerminated, id.String(), data)
		return err
	})
	if errors.Is(err, errSkip) {
		return s.Get(ctx, id)
	}
	if errors.Is(err, store.ErrNotFound) {
		return nil, problem.ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	s.mu.Lock()
	if cancel, ok := s.provisions[id]; ok {
		cancel()
	}
	delete(s.activity, id)
	s.mu.Unlock()
	s.notifier.CloseSession(id, string(reason))
	if sess.ContainerID != nil {
		if err := s.drv.Destroy(context.WithoutCancel(ctx), *sess.ContainerID); err != nil {
			s.log.Warn("xóa môi trường", "session", id, "err", err)
		}
	}
	s.Kick()
	return sess, nil
}

// Extend gia hạn phiên luyện tập (BR-M1.10).
func (s *Service) Extend(ctx context.Context, id uuid.UUID, minutes int) (*store.Session, error) {
	sess, err := s.transition(ctx, id, func(tx pgx.Tx, sess *store.Session) error {
		if sess.Phase != store.PhaseReady && sess.Phase != store.PhaseExpiring {
			return errNotActive
		}
		// Phiên đã quá giờ nhưng Tick chưa xử lý: gia hạn cộng vào giờ cũ vẫn ở quá khứ, phiên bị kết thúc và mất phút
		// gia hạn (review M1).
		if sess.ExpiresAt != nil && !s.now().Before(*sess.ExpiresAt) {
			return errNotActive
		}
		if sess.Priority != string(api.PRACTICE) || sess.ExtensionMinutes+minutes > sess.MaxExtensionMinutes {
			return problem.New(http.StatusConflict, "EXTENSION_LIMIT",
				fmt.Sprintf("Đã gia hạn %d/%d phút; phiên thi không gia hạn", sess.ExtensionMinutes, sess.MaxExtensionMinutes))
		}
		// Khóa tài khoản sau dòng phiên, cùng thứ tự với ghi sổ khi kết thúc phiên; dòng phiên chỉ được cập nhật sau đó
		// nên tạo phiên đang giữ khóa tài khoản không phải chờ dòng phiên này (review PR #72).
		acct, err := store.LockQuotaAccount(ctx, tx, sess.QuotaAccountRef)
		if err != nil {
			return err
		}
		room, err := quotaRoom(ctx, tx, acct, s.now())
		if err != nil {
			return err
		}
		if room.left() < minExtensionMinutes {
			return errQuota(room.message(acct.Ref))
		}
		// Cắt số phút gia hạn về phần còn lại của trần (#113).
		minutes := min(minutes, room.left())
		sess.ExtensionMinutes += minutes
		expires := sess.ExpiresAt.Add(time.Duration(minutes) * time.Minute)
		sess.ExpiresAt = &expires
		if expires.Sub(s.now()) > expiringBefore {
			sess.Phase, sess.ExpiringNotified = store.PhaseReady, false
		}
		return nil
	})
	if errors.Is(err, store.ErrNotFound) {
		return nil, problem.ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	s.notifier.Notify(id, StatusFrame(sess))
	return sess, nil
}

// Exec chạy lệnh kiểm tra hoặc script khôi phục (BR-M1.16).
func (s *Service) Exec(ctx context.Context, id uuid.UUID, req api.ExecRequest) (driver.ExecResult, error) {
	timeout := time.Duration(req.TimeoutSeconds) * time.Second
	if req.Purpose == api.CHECK && timeout > checkMaxTimeout {
		return driver.ExecResult{}, problem.Validation("timeoutSeconds tối đa 15 với purpose CHECK")
	}
	sess, err := s.Get(ctx, id)
	if err != nil {
		return driver.ExecResult{}, err
	}
	if (sess.Phase != store.PhaseReady && sess.Phase != store.PhaseExpiring) || sess.ContainerID == nil {
		return driver.ExecResult{}, errNotActive
	}
	s.mu.Lock()
	if s.busy[id] {
		s.mu.Unlock()
		return driver.ExecResult{}, errExecBusy
	}
	s.busy[id] = true
	s.mu.Unlock()
	defer func() {
		s.mu.Lock()
		delete(s.busy, id)
		s.mu.Unlock()
	}()
	start := time.Now()
	res, err := s.drv.Exec(ctx, *sess.ContainerID, driver.ExecSpec{Purpose: string(req.Purpose), Script: req.Script, Timeout: timeout})
	metrics.ExecDuration.WithLabelValues(string(req.Purpose), metrics.ExecResult(res.ExitCode, res.TimedOut, err)).
		Observe(time.Since(start).Seconds())
	return res, err
}

// IssueTicket cấp vé terminal cho phiên đang chạy (BR-M1.13); vé chỉ trả về một lần, CSDL lưu mã băm.
func (s *Service) IssueTicket(ctx context.Context, id uuid.UUID, mode string, userID uuid.UUID) (string, time.Time, error) {
	sess, err := s.Get(ctx, id)
	if err != nil {
		return "", time.Time{}, err
	}
	if sess.Phase != store.PhaseReady && sess.Phase != store.PhaseExpiring {
		return "", time.Time{}, errNotActive
	}
	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return "", time.Time{}, err
	}
	token := base64.RawURLEncoding.EncodeToString(raw)
	expires := s.now().Add(ticketTTL)
	err = s.store.InTx(ctx, func(tx pgx.Tx) error {
		if err := store.InsertTicket(ctx, tx, token, id, mode, userID, expires); err != nil {
			return err
		}
		if mode == string(api.VIEW) {
			return store.InsertViewAccess(ctx, tx, id, userID)
		}
		return nil
	})
	return token, expires, err
}

// Touch ghi nhận dữ liệu nhập từ terminal (BR-M1.9).
func (s *Service) Touch(id uuid.UUID) {
	s.mu.Lock()
	s.activity[id] = s.now()
	s.mu.Unlock()
}

// ToAPI chuyển phiên sang lược đồ của hợp đồng.
func ToAPI(sess *store.Session) api.Session {
	out := api.Session{
		Id: sess.ID, Phase: api.Phase(sess.Phase), Priority: api.Priority(sess.Priority), OwnerUserId: sess.OwnerUserID,
		CreatedAt: sess.CreatedAt, ReadyAt: sess.ReadyAt, ExpiresAt: sess.ExpiresAt, EndedAt: sess.EndedAt,
		FailureDetail: sess.FailureDetail, Labels: sess.Labels, TtlMinutes: &sess.TTLMinutes,
	}
	if out.Labels == nil {
		out.Labels = map[string]string{}
	}
	if sess.EndReason != nil {
		r := api.EndReason(*sess.EndReason)
		out.EndReason = &r
	}
	if sess.ReadyAt != nil {
		u := usage(sess)
		out.ResourceUsage = &u
	}
	return out
}

func usage(sess *store.Session) api.ResourceUsage {
	u := api.ResourceUsage{MemoryLimitBytes: sess.MemoryLimitBytes, OomKilled: sess.OOMKilled}
	if sess.MemoryPeakBytes != nil {
		u.MemoryPeakBytes = *sess.MemoryPeakBytes
	}
	return u
}

// StatusFrame là khung status gửi tới terminal (CR-DOC-03 mục 6).
func StatusFrame(sess *store.Session) map[string]any {
	f := map[string]any{"type": "status", "phase": sess.Phase}
	if sess.ExpiresAt != nil {
		f["expiresAt"] = sess.ExpiresAt
	}
	return f
}

// Wait hủy các lần dựng môi trường đang chạy rồi chờ goroutine của dịch vụ kết thúc; dùng khi dừng dịch vụ. Không hủy
// thì dừng có kiểm soát chờ lần dựng tới PROVISION_TIMEOUT (5 phút) trong khi Docker chỉ cho 20 giây (review M1, P2);
// phiên còn PROVISIONING được đối soát chuyển FAILED khi khởi động lại.
func (s *Service) Wait() {
	s.mu.Lock()
	for _, cancel := range s.provisions {
		cancel()
	}
	s.mu.Unlock()
	s.wg.Wait()
}
