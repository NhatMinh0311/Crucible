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
		h.account("instructor:a", nil, 30, 10)
		parent := "instructor:a"
		h.account("class:x", &parent, 25, 10)
		id := h.mustCreate(req{quota: "instructor:a"})
		h.settle()
		h.wait(id, store.PhaseReady)
		h.clock.advance(5 * time.Minute)
		if _, err := h.svc.Terminate(ctx, id, api.EndReasonCOMPLETED); err != nil {
			t.Fatal(err)
		}
		// Đã dùng 5 phút, phần chưa chia là 30 − 25 = 5 phút: hết.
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
}
