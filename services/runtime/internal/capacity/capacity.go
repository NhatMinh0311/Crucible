// Package capacity tính sức chứa của máy phiên theo bộ nhớ (CR-MOD-M1 mục 5.1), quyết định cấp phiên trong hàng đợi
// (mục 5.2, BR-M1.4–BR-M1.7) và tìm khung giờ còn chỗ. Gói chỉ tính toán, không truy cập CSDL hay Docker.
package capacity

import (
	"cmp"
	"math"
	"slices"
	"time"
)

// ForwarderMemory là giới hạn bộ nhớ của bộ chuyển tiếp mạng mirror của mỗi phiên (CR-MOD-M1 mục 3.2).
const ForwarderMemory = 32 << 20

// Costs tính chi phí bộ nhớ của phiên và của chỗ đặt trước.
type Costs struct {
	// Profiles là bộ nhớ của từng mức tài nguyên (CR-DOC-04 mục 10).
	Profiles map[string]int64
	// Overhead là SANDBOX_OVERHEAD_MEMORY, cộng cho mỗi container chạy trong sandbox.
	Overhead int64
	// Mirror: bản cài đặt có máy chủ gói (MIRROR_CONTAINER khác rỗng), phiên mirror có bộ chuyển tiếp riêng.
	Mirror bool
}

// Session trả chi phí của một phiên theo mức tài nguyên và mạng.
func (c Costs) Session(profile, network string) int64 {
	cost := c.Profiles[profile] + c.Overhead
	if network == "mirror" && c.Mirror {
		cost += ForwarderMemory + c.Overhead
	}
	return cost
}

// Slot trả chi phí một chỗ đặt trước: tính cả bộ chuyển tiếp vì M1 không biết bài thi có dùng mạng mirror (spec 006
// mục 8).
func (c Costs) Slot(profile string) int64 { return c.Session(profile, "mirror") }

// Hold là lượng bộ nhớ bị giữ trong khoảng [From, To).
type Hold struct {
	From, To time.Time
	Bytes    int64
}

// forever là mốc cuối của lượng giữ không có hạn (phiên đang chạy).
var forever = time.Date(9999, 1, 1, 0, 0, 0, 0, time.UTC)

// MaxOverlap trả tổng lớn nhất của các lượng giữ cùng lúc tại một thời điểm trong [from, to).
func MaxOverlap(holds []Hold, from, to time.Time) int64 {
	type event struct {
		at    time.Time
		delta int64
	}
	var base int64
	var events []event
	for _, h := range holds {
		if !h.From.Before(to) || !h.To.After(from) {
			continue
		}
		if h.From.After(from) {
			events = append(events, event{h.From, h.Bytes})
		} else {
			base += h.Bytes
		}
		if h.To.Before(to) {
			events = append(events, event{h.To, -h.Bytes})
		}
	}
	// Khoảng nửa mở: tại cùng một mốc, lượng giữ kết thúc được trừ trước khi lượng giữ mới được cộng.
	slices.SortFunc(events, func(a, b event) int {
		if c := a.at.Compare(b.at); c != 0 {
			return c
		}
		return cmp.Compare(a.delta, b.delta)
	})
	peak, cur := base, base
	for _, e := range events {
		cur += e.delta
		peak = max(peak, cur)
	}
	return peak
}

// Reservable trả số byte còn đặt trước được cho khung giữ chỗ [from, to): ratio × bộ nhớ dành cho phiên trừ tổng đặt
// trước chồng lấn lớn nhất, không âm (BR-M1.7).
func Reservable(available int64, ratio float64, holds []Hold, from, to time.Time) int64 {
	return max(0, int64(math.Floor(ratio*float64(available)))-MaxOverlap(holds, from, to))
}

// Reservation là một đặt trước đang có hiệu lực, giữ Slots × SlotCost byte trong [HoldFrom, HoldTo).
type Reservation struct {
	ID       string
	Ref      string
	Profile  string
	Slots    int
	SlotCost int64
	HoldFrom time.Time
	HoldTo   time.Time
}

// Active là một phiên đã được cấp và chưa kết thúc.
type Active struct {
	Bytes int64
	// Reserved: phiên được cấp vào chỗ của đặt trước ReservationID.
	Reserved      bool
	ReservationID string
}

// Pending là một phiên đang chờ cấp.
type Pending struct {
	ID             string
	Priority       string
	CreatedAt      time.Time
	Profile        string
	Bytes          int64
	ReservationRef string
	TTL            time.Duration
}

// State là trạng thái sức chứa tại thời điểm Now. Available là bộ nhớ dành cho phiên; 0 khi chưa biết.
type State struct {
	Available    int64
	Now          time.Time
	Active       []Active
	Reservations []Reservation
}

// Decision là một phiên được cấp.
type Decision struct {
	ID            string
	Bytes         int64
	Reserved      bool
	ReservationID string
}

func rank(priority string) int {
	switch priority {
	case "EXAM":
		return 0
	case "PRACTICE":
		return 1
	}
	return 2
}

// Order sắp phiên chờ theo BR-M1.4: EXAM > PRACTICE > LAB_CI, cùng ưu tiên thì theo thời điểm tạo.
func Order(p []Pending) {
	slices.SortStableFunc(p, func(a, b Pending) int {
		if c := cmp.Compare(rank(a.Priority), rank(b.Priority)); c != 0 {
			return c
		}
		if c := a.CreatedAt.Compare(b.CreatedAt); c != 0 {
			return c
		}
		return cmp.Compare(a.ID, b.ID)
	})
}

// Admit quyết định các phiên chờ được cấp (CR-MOD-M1 mục 5.2, spec 006 FR-002–FR-004).
//
// Phiên EXAM có reservationRef của đặt trước đang giữ chỗ, cùng mức tài nguyên và còn chỗ được cấp vào chỗ đặt trước.
// Phiên khác dùng sức chứa chung: được cấp khi tổng chi phí của phiên đang chạy cộng lượng giữ lớn nhất của đặt trước
// trong [Now, Now + TTL) cộng chi phí của phiên không vượt Available. Phiên không cấp được chặn mọi phiên cùng hoặc thấp
// ưu tiên hơn dùng sức chứa chung, để phiên nhỏ không chen trước phiên lớn đang chờ. Phiên đang chạy không bao giờ bị
// dừng (BR-M1.5).
func Admit(st State, pending []Pending) []Decision {
	if st.Available <= 0 {
		return nil
	}
	ps := slices.Clone(pending)
	Order(ps)

	byID := make(map[string]Reservation, len(st.Reservations))
	holds := make([]Hold, 0, len(st.Reservations)+len(st.Active))
	for _, r := range st.Reservations {
		byID[r.ID] = r
		holds = append(holds, Hold{From: r.HoldFrom, To: r.HoldTo, Bytes: int64(r.Slots) * r.SlotCost})
	}
	inUse := map[string]int{}
	var shared int64
	for _, a := range st.Active {
		if r, ok := byID[a.ReservationID]; ok && a.Reserved {
			// Trong khung giữ chỗ, phiên nằm trong phần đặt trước; sau đó tính vào sức chứa chung.
			inUse[r.ID]++
			holds = append(holds, Hold{From: r.HoldTo, To: forever, Bytes: a.Bytes})
			continue
		}
		shared += a.Bytes
	}

	blocked := math.MaxInt
	var out []Decision
	for _, p := range ps {
		if r, ok := reservedSlot(st, p, inUse); ok {
			inUse[r.ID]++
			holds = append(holds, Hold{From: r.HoldTo, To: forever, Bytes: p.Bytes})
			out = append(out, Decision{ID: p.ID, Bytes: p.Bytes, Reserved: true, ReservationID: r.ID})
			continue
		}
		rk := rank(p.Priority)
		if rk >= blocked {
			continue
		}
		ttl := max(p.TTL, time.Minute)
		if shared+MaxOverlap(holds, st.Now, st.Now.Add(ttl))+p.Bytes <= st.Available {
			shared += p.Bytes
			out = append(out, Decision{ID: p.ID, Bytes: p.Bytes})
			continue
		}
		blocked = rk
	}
	return out
}

func reservedSlot(st State, p Pending, inUse map[string]int) (Reservation, bool) {
	if p.Priority != "EXAM" || p.ReservationRef == "" {
		return Reservation{}, false
	}
	for _, r := range st.Reservations {
		if r.Ref == p.ReservationRef && r.Profile == p.Profile && !st.Now.Before(r.HoldFrom) && st.Now.Before(r.HoldTo) &&
			inUse[r.ID] < r.Slots {
			return r, true
		}
	}
	return Reservation{}, false
}

// Usage trả bộ nhớ đã cấp cho phiên đang chạy và bộ nhớ đặt trước đang giữ mà chưa có phiên dùng tại Now (chỉ số
// crucible_capacity_bytes, spec 011).
func (st State) Usage() (used, reserved int64) {
	inUse := map[string]int{}
	for _, a := range st.Active {
		used += a.Bytes
		if a.Reserved {
			inUse[a.ReservationID]++
		}
	}
	for _, r := range st.Reservations {
		if st.Now.Before(r.HoldFrom) || !st.Now.Before(r.HoldTo) {
			continue
		}
		reserved += int64(max(0, r.Slots-inUse[r.ID])) * r.SlotCost
	}
	return used, reserved
}
