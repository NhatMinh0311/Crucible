// Package capacity tính sức chứa của máy phiên theo bộ nhớ (CR-MOD-M1 mục 5.1), quyết định cấp phiên trong hàng đợi
// (mục 5.2, BR-M1.4–BR-M1.7) và tìm khung giờ còn chỗ. Gói chỉ tính toán, không truy cập CSDL hay Docker.
package capacity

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
