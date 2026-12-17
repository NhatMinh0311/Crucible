package capacity_test

import (
	"slices"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
)

const slot = 320 << 20 // một phiên small không có máy chủ gói

var t0 = vn("2026-12-14 08:30:00")

func pending(id, priority string, minutesAfter int, bytes int64) capacity.Pending {
	return capacity.Pending{ID: id, Priority: priority, CreatedAt: t0.Add(time.Duration(minutesAfter) * time.Minute),
		Profile: "small", Bytes: bytes, TTL: time.Hour}
}

func admitted(ds []capacity.Decision) []string {
	out := []string{}
	for _, d := range ds {
		id := d.ID
		if d.Reserved {
			id += "*"
		}
		out = append(out, id)
	}
	return out
}

func TestAdmit(t *testing.T) {
	// Đặt trước 8 chỗ giữ từ 8:15 tới 10:00 (đang trong khung giữ chỗ lúc 8:30).
	holding := capacity.Reservation{ID: "r1", Ref: "exam:1", Profile: "small", Slots: 8, SlotCost: slot,
		HoldFrom: t0.Add(-15 * time.Minute), HoldTo: t0.Add(90 * time.Minute)}
	// Đặt trước 8 chỗ giữ từ 8:45.
	upcoming := holding
	upcoming.HoldFrom = t0.Add(15 * time.Minute)

	cases := []struct {
		name    string
		state   capacity.State
		pending []capacity.Pending
		want    []string
	}{
		{
			name:    "AC-R2.1 hết chỗ thì chờ theo thời điểm tạo",
			state:   capacity.State{Available: 2 * slot, Now: t0},
			pending: []capacity.Pending{pending("c", "PRACTICE", 3, slot), pending("a", "PRACTICE", 1, slot), pending("b", "PRACTICE", 2, slot)},
			want:    []string{"a", "b"},
		},
		{
			name:    "BR-M1.4 EXAM trước PRACTICE trước LAB_CI",
			state:   capacity.State{Available: slot, Now: t0},
			pending: []capacity.Pending{pending("ci", "LAB_CI", 0, slot), pending("p", "PRACTICE", 1, slot), pending("e", "EXAM", 2, slot)},
			want:    []string{"e"},
		},
		{
			name:    "BR-M1.5 phiên đang chạy giữ chỗ, không bị dừng",
			state:   capacity.State{Available: 2 * slot, Now: t0, Active: []capacity.Active{{Bytes: slot}, {Bytes: slot}}},
			pending: []capacity.Pending{pending("e", "EXAM", 0, slot)},
			want:    []string{},
		},
		{
			name:  "BR-M1.4 phiên không cấp được chặn phiên cùng và thấp ưu tiên hơn",
			state: capacity.State{Available: 2 * slot, Now: t0, Active: []capacity.Active{{Bytes: slot}}},
			pending: []capacity.Pending{pending("lon", "EXAM", 0, 2*slot), pending("e2", "EXAM", 1, slot),
				pending("p", "PRACTICE", 2, slot)},
			want: []string{},
		},
		{
			name: "BR-M1.6 AC-R2.2 chỗ đặt trước chỉ cấp cho phiên thi của kỳ thi đó",
			state: capacity.State{Available: 10 * slot, Now: t0, Reservations: []capacity.Reservation{holding},
				Active: []capacity.Active{{Bytes: slot}, {Bytes: slot}}},
			pending: []capacity.Pending{pending("p", "PRACTICE", 0, slot), withRef(pending("e", "EXAM", 1, slot), "exam:1"),
				withRef(pending("khac", "EXAM", 2, slot), "exam:2")},
			want: []string{"e*"},
		},
		{
			name: "AC-L2.13 hết chỗ đặt trước thì dùng sức chứa chung với ưu tiên EXAM",
			state: capacity.State{Available: 4 * slot, Now: t0, Reservations: []capacity.Reservation{withSlots(holding, 2)},
				Active: []capacity.Active{{Bytes: slot, ReservationID: "r1", Reserved: true}, {Bytes: slot, ReservationID: "r1", Reserved: true}}},
			pending: []capacity.Pending{withRef(pending("e", "EXAM", 0, slot), "exam:1"), pending("p", "PRACTICE", 1, slot)},
			want:    []string{"e", "p"},
		},
		{
			name:    "spec 006 mục 8 cấp phiên xét đặt trước sắp giữ chỗ trong thời gian của phiên",
			state:   capacity.State{Available: 10 * slot, Now: t0, Reservations: []capacity.Reservation{upcoming}, Active: []capacity.Active{{Bytes: slot}, {Bytes: slot}}},
			pending: []capacity.Pending{pending("p", "PRACTICE", 0, slot)},
			want:    []string{},
		},
		{
			name:    "phiên ngắn kết thúc trước khung giữ chỗ được cấp",
			state:   capacity.State{Available: 10 * slot, Now: t0, Reservations: []capacity.Reservation{upcoming}, Active: []capacity.Active{{Bytes: slot}, {Bytes: slot}}},
			pending: []capacity.Pending{withTTL(pending("p", "PRACTICE", 0, slot), 10*time.Minute)},
			want:    []string{"p"},
		},
		{
			name:    "phiên thi khác mức tài nguyên của đặt trước dùng sức chứa chung",
			state:   capacity.State{Available: 9 * slot, Now: t0, Reservations: []capacity.Reservation{holding}},
			pending: []capacity.Pending{withProfile(withRef(pending("e", "EXAM", 0, 2*slot), "exam:1"), "medium")},
			want:    []string{},
		},
		{
			name: "sau khung giữ chỗ phiên của đặt trước tính vào sức chứa chung",
			state: capacity.State{Available: 3 * slot, Now: t0, Reservations: []capacity.Reservation{ended(holding)},
				Active: []capacity.Active{{Bytes: slot, ReservationID: "r1", Reserved: true}, {Bytes: slot, ReservationID: "r1", Reserved: true}}},
			pending: []capacity.Pending{pending("a", "PRACTICE", 0, slot), pending("b", "PRACTICE", 1, slot)},
			want:    []string{"a"},
		},
		{
			name:    "chưa biết bộ nhớ của máy phiên thì không cấp",
			state:   capacity.State{Available: 0, Now: t0, Reservations: []capacity.Reservation{holding}},
			pending: []capacity.Pending{withRef(pending("e", "EXAM", 0, slot), "exam:1")},
			want:    []string{},
		},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got := admitted(capacity.Admit(c.state, c.pending))
			if !slices.Equal(got, c.want) {
				t.Fatalf("cấp %v, mong đợi %v", got, c.want)
			}
		})
	}
}

// R04: vị trí trong hàng đợi theo thứ tự của BR-M1.4.
func TestOrder(t *testing.T) {
	p := []capacity.Pending{pending("ci", "LAB_CI", 0, slot), pending("p2", "PRACTICE", 2, slot),
		pending("e", "EXAM", 3, slot), pending("p1", "PRACTICE", 1, slot)}
	capacity.Order(p)
	var ids []string
	for _, x := range p {
		ids = append(ids, x.ID)
	}
	if want := []string{"e", "p1", "p2", "ci"}; !slices.Equal(ids, want) {
		t.Fatalf("thứ tự %v, mong đợi %v", ids, want)
	}
}

// BR-M1.7: tổng chỗ đặt trước chồng lấn không vượt tỉ lệ của sức chứa.
func TestReservable(t *testing.T) {
	at := func(h, m int) time.Time { return time.Date(2026, 12, 14, h, m, 0, 0, capacity.VN) }
	hold := func(fromH, toH int, slots int64) capacity.Hold {
		return capacity.Hold{From: at(fromH, 0), To: at(toH, 0), Bytes: slots * slot}
	}
	cases := []struct {
		name  string
		holds []capacity.Hold
		want  int64
	}{
		{"không có đặt trước", nil, 8},
		{"một đặt trước chồng lấn", []capacity.Hold{hold(8, 10, 3)}, 5},
		{"đặt trước không chồng lấn không tính", []capacity.Hold{hold(6, 8, 7), hold(11, 12, 7)}, 8},
		{"lấy thời điểm đông nhất", []capacity.Hold{hold(8, 9, 2), hold(9, 11, 4), hold(10, 12, 3)}, 1},
		{"vượt giới hạn không âm", []capacity.Hold{hold(8, 12, 9)}, 0},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got := capacity.Reservable(10*slot, 0.8, c.holds, at(8, 0), at(11, 0)) / slot
			if got != c.want {
				t.Fatalf("còn %d chỗ, mong đợi %d", got, c.want)
			}
		})
	}
}

func withRef(p capacity.Pending, ref string) capacity.Pending      { p.ReservationRef = ref; return p }
func withTTL(p capacity.Pending, d time.Duration) capacity.Pending { p.TTL = d; return p }
func withProfile(p capacity.Pending, prof string) capacity.Pending { p.Profile = prof; return p }
func withSlots(r capacity.Reservation, n int) capacity.Reservation { r.Slots = n; return r }
func ended(r capacity.Reservation) capacity.Reservation {
	r.HoldFrom, r.HoldTo = t0.Add(-2*time.Hour), t0.Add(-time.Minute)
	return r
}

// spec 011 FR-002: bộ nhớ đặt trước đang giữ chỉ tính phần chưa có phiên dùng, và chỉ trong khung giữ chỗ.
func TestUsage(t *testing.T) {
	now := time.Date(2026, 12, 16, 8, 0, 0, 0, time.UTC)
	st := capacity.State{Now: now,
		Active: []capacity.Active{{Bytes: slot}, {Bytes: slot, Reserved: true, ReservationID: "r1"}},
		Reservations: []capacity.Reservation{
			{ID: "r1", Slots: 3, SlotCost: slot, HoldFrom: now.Add(-time.Minute), HoldTo: now.Add(time.Hour)},
			{ID: "r2", Slots: 5, SlotCost: slot, HoldFrom: now.Add(time.Minute), HoldTo: now.Add(time.Hour)},
		}}
	used, reserved := st.Usage()
	if used != 2*slot || reserved != 2*slot {
		t.Errorf("Usage = %d, %d; mong đợi %d, %d", used, reserved, 2*slot, 2*slot)
	}
}
