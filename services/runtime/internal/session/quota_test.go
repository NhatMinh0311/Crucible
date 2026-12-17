package session_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/problem"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func (h *harness) account(ref string, parent *string, weekly, concurrent int) {
	h.t.Helper()
	_, err := h.store.Pool.Exec(context.Background(), `INSERT INTO quota_accounts (ref, parent_ref, weekly_minutes,
		max_concurrent_sessions) VALUES ($1, $2, $3, $4)`, ref, parent, weekly, concurrent)
	if err != nil {
		h.t.Fatal(err)
	}
}

func (h *harness) ledger(id uuid.UUID) (minutes int, week time.Time, ref string) {
	h.t.Helper()
	err := h.store.Pool.QueryRow(context.Background(), `SELECT minutes, week_start, quota_account_ref FROM usage_ledger
		WHERE session_id = $1`, id).Scan(&minutes, &week, &ref)
	if err != nil {
		h.t.Fatalf("dòng sổ của %s: %v", id, err)
	}
	return
}

func code(err error) string {
	var p *problem.Error
	if errors.As(err, &p) {
		return p.Code
	}
	return ""
}

func TestQuota(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("AC-R2.4 BR-M1.2 hết giờ máy của tuần thì PRACTICE bị từ chối, EXAM vẫn được", func(t *testing.T) {
		h := newHarness(t, pg, 4*small)
		h.account("class:a", nil, 10, 10)
		id := h.mustCreate(req{quota: "class:a"})
		h.settle()
		h.wait(id, store.PhaseReady)
		h.clock.advance(10 * time.Minute)
		if _, err := h.svc.Terminate(ctx, id, api.EndReasonCOMPLETED); err != nil {
			t.Fatal(err)
		}
		if _, err := h.create(req{quota: "class:a"}); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("mong đợi QUOTA_EXHAUSTED, nhận %v", err)
		}
		if _, err := h.create(req{quota: "class:a", priority: api.EXAM}); err != nil {
			t.Fatalf("phiên thi không bị chặn bởi giờ máy: %v", err)
		}
	})

	t.Run("BR-M1.18 phiên của giảng viên chỉ dùng phần trần chưa chia cho lớp", func(t *testing.T) {
		// Quyết định 16/12/2026: tổng tiêu thụ của giảng viên và các lớp không vượt trần.
		h := newHarness(t, pg, 4*small)
		h.account("instructor:a", nil, 40, 10)
		parent := "instructor:a"
		h.account("class:x", &parent, 25, 10)
		id := h.mustCreate(req{quota: "instructor:a"})
		h.settle()
		h.wait(id, store.PhaseReady)
		h.clock.advance(6 * time.Minute)
		if _, err := h.svc.Terminate(ctx, id, api.EndReasonCOMPLETED); err != nil {
			t.Fatal(err)
		}
		// Phần chưa chia là 40 − 25 = 15 phút, đã dùng 6: còn 9, dưới thời hạn nhỏ nhất 10 phút.
		if _, err := h.create(req{quota: "instructor:a"}); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("mong đợi QUOTA_EXHAUSTED khi dùng hết phần chưa chia, nhận %v", err)
		}
		if _, err := h.create(req{quota: "class:x"}); err != nil {
			t.Fatalf("lớp vẫn còn phần đã chia: %v", err)
		}
	})

	t.Run("BR-M1.2 đạt số phiên đồng thời của tài khoản thì PRACTICE bị từ chối", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		h.account("class:b", nil, 1000, 1)
		h.mustCreate(req{quota: "class:b"}) // còn chờ vẫn tính
		if _, err := h.create(req{quota: "class:b"}); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("mong đợi QUOTA_EXHAUSTED, nhận %v", err)
		}
	})

	t.Run("BR-M1.19 AC-R2.6 tổng phiên của tài khoản gốc và các lớp không vượt trần", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		root := "instructor:x"
		h.account(root, nil, 1000, 3)
		for _, c := range []string{"class:x1", "class:x2", "class:x3"} {
			h.account(c, &root, 100, 10)
		}
		h.mustCreate(req{quota: "class:x1"})
		h.mustCreate(req{quota: "class:x1"})
		h.mustCreate(req{quota: "class:x2"})
		if _, err := h.create(req{quota: "class:x3"}); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("lớp thứ ba vượt trần của giảng viên, nhận %v", err)
		}
		if _, err := h.create(req{quota: root}); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("phiên tính thẳng vào tài khoản gốc cũng bị chặn, nhận %v", err)
		}
	})

	t.Run("BR-M1.2 phiên LAB_CI tính vào tài khoản nhưng không bị chặn", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		h.account("system:lab-ci", nil, 0, 0)
		if _, err := h.create(req{quota: "system:lab-ci", priority: api.LABCI}); err != nil {
			t.Fatal(err)
		}
	})

	t.Run("AC-R2.5 BR-M1.3 sổ ghi số phút làm tròn lên, kể cả kết thúc bất thường", func(t *testing.T) {
		h := newHarness(t, pg, 2*small)
		id := h.mustCreate(req{})
		h.settle()
		ready := h.wait(id, store.PhaseReady).ReadyAt
		h.clock.advance(20*time.Minute + time.Second)
		if _, err := h.svc.Terminate(ctx, id, api.EndReasonOUTOFMEMORY); err != nil {
			t.Fatal(err)
		}
		minutes, week, ref := h.ledger(id)
		ended := ready.Add(20*time.Minute + time.Second)
		if minutes != 21 || ref != "class:test" || !week.Equal(time.Date(capacity.WeekStart(ended).Year(),
			capacity.WeekStart(ended).Month(), capacity.WeekStart(ended).Day(), 0, 0, 0, 0, time.UTC)) {
			t.Fatalf("sổ: %d phút, tuần %v, tài khoản %s", minutes, week, ref)
		}
	})

	t.Run("BR-M1.3 phiên chưa từng sẵn sàng ghi 0 phút", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		id := h.mustCreate(req{})
		h.clock.advance(11 * time.Minute)
		h.settle()
		h.wait(id, store.PhaseFailed)
		if minutes, _, _ := h.ledger(id); minutes != 0 {
			t.Fatalf("%d phút", minutes)
		}
	})

	t.Run("spec 006 mục 8 tài khoản chưa có được tạo với giá trị mặc định", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		if _, err := h.create(req{quota: "instructor:moi"}); err != nil {
			t.Fatal(err)
		}
		var weekly, concurrent int
		var slotHours *int
		var parent *string
		err := h.store.Pool.QueryRow(ctx, `SELECT parent_ref, weekly_minutes, max_concurrent_sessions,
			monthly_reservation_slot_hours FROM quota_accounts WHERE ref = 'instructor:moi'`).Scan(&parent, &weekly, &concurrent, &slotHours)
		if err != nil || parent != nil || weekly != 6000 || concurrent != 60 || slotHours == nil || *slotHours != 300 {
			t.Fatalf("tài khoản: %v %d %d %v %v", parent, weekly, concurrent, slotHours, err)
		}
	})

	t.Run("AC-R2.9 BR-M1.2 phiên chưa kết thúc giữ chỗ trong trần, thời hạn phiên mới bị cắt", func(t *testing.T) {
		h := newHarness(t, pg, 4*small)
		h.account("class:h", nil, 100, 10)
		mustSess := func(r req) api.Session {
			t.Helper()
			out, err := h.create(r)
			if err != nil {
				t.Fatal(err)
			}
			return out
		}
		first := mustSess(req{quota: "class:h", ttl: 60})
		if first.TtlMinutes == nil || *first.TtlMinutes != 60 {
			t.Fatalf("phiên đầu: ttlMinutes %v", first.TtlMinutes)
		}
		second := mustSess(req{quota: "class:h", ttl: 60})
		if second.TtlMinutes == nil || *second.TtlMinutes != 40 {
			t.Fatalf("phiên thứ hai phải bị cắt còn 40 phút, nhận %v", second.TtlMinutes)
		}
		if _, err := h.create(req{quota: "class:h", ttl: 60}); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("hết phần còn lại thì từ chối, nhận %v", err)
		}
		h.settle()
		h.wait(first.Id, store.PhaseReady)
		h.clock.advance(5 * time.Minute)
		if _, err := h.svc.Terminate(ctx, first.Id, api.EndReasonCOMPLETED); err != nil {
			t.Fatal(err)
		}
		// Phiên đầu ghi sổ số phút thực tế (5 phút, làm tròn lên) và trả lại phần chưa dùng; phiên thứ hai còn giữ 40.
		used, _, _ := h.ledger(first.Id)
		if used < 5 || used > 6 {
			t.Fatalf("phiên đầu ghi sổ %d phút", used)
		}
		third := mustSess(req{quota: "class:h", ttl: 60})
		if want := 100 - used - 40; third.TtlMinutes == nil || *third.TtlMinutes != want {
			t.Fatalf("phiên thứ ba: ttlMinutes %d, mong đợi %d", *third.TtlMinutes, want)
		}
		sess := h.wait(second.Id, store.PhaseReady)
		if got := sess.ExpiresAt.Sub(*sess.ReadyAt); got != 40*time.Minute {
			t.Fatalf("phiên bị cắt hết hạn sau %v", got)
		}
	})

	t.Run("AC-R2.9 BR-M1.10 gia hạn bị cắt về phần còn lại của trần, hết thì 402", func(t *testing.T) {
		h := newHarness(t, pg, 4*small)
		h.account("class:e", nil, 70, 10)
		id := h.mustCreate(req{quota: "class:e", ttl: 60})
		h.settle()
		ready := *h.wait(id, store.PhaseReady).ReadyAt
		sess, err := h.svc.Extend(ctx, id, 30)
		if err != nil {
			t.Fatal(err)
		}
		if sess.ExtensionMinutes != 10 || !sess.ExpiresAt.Equal(ready.Add(70*time.Minute)) {
			t.Fatalf("gia hạn phải bị cắt còn 10 phút: %d phút, hết hạn %v", sess.ExtensionMinutes, sess.ExpiresAt)
		}
		if _, err := h.svc.Extend(ctx, id, 5); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("hết phần còn lại thì từ chối gia hạn, nhận %v", err)
		}
	})

	t.Run("AC-R2.9 BR-M1.3 sổ không vượt thời hạn cộng gia hạn đã cấp", func(t *testing.T) {
		// Kiểm cả đường kết thúc: terminateIf cắt endedAt về expiresAt, phép min trong finish là chốt phòng hờ phía sau.
		h := newHarness(t, pg, 2*small)
		id := h.mustCreate(req{ttl: 10})
		h.settle()
		h.wait(id, store.PhaseReady)
		h.clock.advance(10*time.Minute + 30*time.Second)
		if _, err := h.svc.Terminate(ctx, id, api.EndReasonEXPIRED); err != nil {
			t.Fatal(err)
		}
		if minutes, _, _ := h.ledger(id); minutes != 10 {
			t.Fatalf("sổ ghi %d phút, mong đợi 10", minutes)
		}
	})

	t.Run("AC-R2.9 tạo phiên đồng thời không vượt trần", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		h.account("class:c", nil, 60, 50)
		const n = 8
		errs := make(chan error, n)
		for range n {
			go func() {
				_, err := h.svc.Create(ctx, "test", uuid.New(), api.SessionCreate{
					OwnerUserId: uuid.New(), Priority: api.PRACTICE, QuotaAccountRef: "class:c",
					Environment: api.RenderedEnvironment{Image: "img/lab:1", Profile: api.Small, Network: "none",
						TtlMinutes: 30, IdleMinutes: 30, MaxExtensionMinutes: 30},
				})
				errs <- err
			}()
		}
		ok := 0
		for range n {
			if err := <-errs; err == nil {
				ok++
			} else if code(err) != "QUOTA_EXHAUSTED" {
				t.Fatalf("lỗi ngoài mong đợi: %v", err)
			}
		}
		if ok != 2 {
			t.Fatalf("trần 60 phút với phiên 30 phút chỉ cho 2 phiên, nhận %d", ok)
		}
	})

	t.Run("AC-R2.9 BR-M1.10 vượt maxExtensionMinutes báo 409 trước khi xét hạn mức", func(t *testing.T) {
		h := newHarness(t, pg, 4*small)
		h.account("class:o", nil, 60, 10)
		id := h.mustCreate(req{quota: "class:o", ttl: 60})
		h.settle()
		h.wait(id, store.PhaseReady)
		if _, err := h.svc.Extend(ctx, id, 35); code(err) != "EXTENSION_LIMIT" {
			t.Fatalf("mong đợi EXTENSION_LIMIT, nhận %v", err)
		}
		if _, err := h.svc.Extend(ctx, id, 10); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("mong đợi QUOTA_EXHAUSTED, nhận %v", err)
		}
	})

	t.Run("AC-R2.9 BR-M1.10 gia hạn đồng thời trên cùng tài khoản không vượt trần", func(t *testing.T) {
		h := newHarness(t, pg, 4*small)
		h.account("class:g", nil, 130, 10)
		a := h.mustCreate(req{quota: "class:g", ttl: 60})
		b := h.mustCreate(req{quota: "class:g", ttl: 60})
		h.settle()
		h.wait(a, store.PhaseReady)
		h.wait(b, store.PhaseReady)
		// Còn 130 − 120 = 10 phút cho cả hai yêu cầu gia hạn 10 phút.
		type result struct {
			sess *store.Session
			err  error
		}
		out := make(chan result, 2)
		for _, id := range []uuid.UUID{a, b} {
			go func() {
				sess, err := h.svc.Extend(ctx, id, 10)
				out <- result{sess, err}
			}()
		}
		granted := 0
		for range 2 {
			r := <-out
			switch {
			case r.err == nil:
				granted += r.sess.ExtensionMinutes
			case code(r.err) != "QUOTA_EXHAUSTED":
				t.Fatalf("lỗi ngoài mong đợi: %v", r.err)
			}
		}
		if granted != 10 {
			t.Fatalf("tổng gia hạn được cấp %d phút, mong đợi 10", granted)
		}
	})

	t.Run("AC-R2.9 BR-M1.18 phiên của tài khoản gốc giữ chỗ trong phần chưa chia", func(t *testing.T) {
		h := newHarness(t, pg, 0)
		root := "instructor:r"
		h.account(root, nil, 100, 10)
		h.account("class:r1", &root, 40, 10)
		mustSess := func(r req) api.Session {
			t.Helper()
			out, err := h.create(r)
			if err != nil {
				t.Fatal(err)
			}
			return out
		}
		if got := mustSess(req{quota: root, ttl: 60}); *got.TtlMinutes != 60 {
			t.Fatalf("phiên của giảng viên: ttlMinutes %d, mong đợi 60", *got.TtlMinutes)
		}
		if _, err := h.create(req{quota: root, ttl: 60}); code(err) != "QUOTA_EXHAUSTED" {
			t.Fatalf("phần chưa chia 60 phút đã giữ hết, nhận %v", err)
		}
		if got := mustSess(req{quota: "class:r1", ttl: 60}); *got.TtlMinutes != 40 {
			t.Fatalf("phiên của lớp: ttlMinutes %d, mong đợi 40", *got.TtlMinutes)
		}
	})

}
