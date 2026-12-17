package apitest

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// Spec 015 SC-001: API quản trị cho SCR-40 và quyền ADMIN cho phòng thử.

func (h *harness) waitPhases(want map[string]int) map[string]any {
	h.t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for {
		_, b := h.do(admin, http.MethodGet, "/v1/sessions?size=100", nil)
		got := map[string]int{}
		items, _ := b["items"].([]any)
		for _, it := range items {
			got[it.(map[string]any)["phase"].(string)]++
		}
		if fmt.Sprint(got) == fmt.Sprint(want) {
			return b
		}
		if time.Now().After(deadline) {
			h.t.Fatalf("pha của phiên %v, chờ %v", got, want)
		}
		time.Sleep(20 * time.Millisecond)
	}
}

func adminSessionBody(owner string, extra map[string]any) map[string]any {
	body := map[string]any{"ownerUserId": owner, "priority": "PRACTICE", "quotaAccountRef": "demo:admin",
		"environment": map[string]any{"image": "img/lab:1", "profile": "small", "ttlMinutes": 60, "idleMinutes": 15,
			"maxExtensionMinutes": 30, "network": "none"}}
	for k, v := range extra {
		body[k] = v
	}
	return body
}

func TestAdminAPI(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("FR-001 FR-003 FR-007 người không phải ADMIN nhận 403", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		for _, c := range []caller{student, learning} {
			for _, path := range []string{"/v1/sessions", "/v1/lab"} {
				if code, b := h.do(c, http.MethodGet, path, nil); code != http.StatusForbidden || b["code"] != "FORBIDDEN" {
					t.Errorf("%s %s: %d %v", c.sub, path, code, b)
				}
			}
		}
		from := time.Now().UTC().Format(time.RFC3339)
		to := time.Now().UTC().Add(time.Hour).Format(time.RFC3339)
		if code, _ := h.do(student, http.MethodGet, "/v1/reservations?from="+from+"&to="+to, nil); code != http.StatusForbidden {
			t.Errorf("học viên liệt kê đặt trước: %d", code)
		}
	})

	t.Run("FR-004 FR-005 FR-006 ADMIN tạo phiên cho chính mình, xem trực tiếp, đọc bản ghi; không mạo danh", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		if code, b := h.do(admin, http.MethodPost, "/v1/sessions", adminSessionBody(student.sub, nil), "Idempotency-Key", newKey()); code != http.StatusForbidden {
			t.Errorf("ADMIN tạo phiên cho người khác: %d %v", code, b)
		}
		if code, _ := h.do(student, http.MethodPost, "/v1/sessions", adminSessionBody(student.sub, nil), "Idempotency-Key", newKey()); code != http.StatusForbidden {
			t.Errorf("học viên tự tạo phiên: %d", code)
		}
		code, b := h.do(admin, http.MethodPost, "/v1/sessions", adminSessionBody(admin.sub, map[string]any{
			"labels": map[string]any{"attemptId": "lượt-thi-thật"}, "recordInput": true}), "Idempotency-Key", newKey())
		if code != http.StatusAccepted {
			t.Fatalf("ADMIN tạo phiên thử: %d %v", code, b)
		}
		id := b["id"].(string)
		// Spec 015 mục 5: nhãn của phiên thử cố định, không ghi dòng lệnh.
		if labels, _ := b["labels"].(map[string]any); fmt.Sprint(labels) != "map[sandbox:admin]" {
			t.Errorf("nhãn của phiên thử: %v", b["labels"])
		}
		if s, err := store.GetSession(ctx, h.store.Pool, uuid.MustParse(id)); err != nil || s.RecordInput {
			t.Errorf("phiên thử ghi dòng lệnh: %v %v", s, err)
		}
		h.waitPhases(map[string]int{"READY": 1})
		if code, b := h.do(admin, http.MethodPost, "/v1/sessions/"+id+"/terminal-tickets", nil); code != http.StatusCreated || b["mode"] != "INTERACTIVE" {
			t.Errorf("vé tương tác của chủ phiên: %d %v", code, b)
		}
		if code, b := h.do(admin, http.MethodPost, "/v1/sessions/"+id+"/view-tickets", map[string]any{"viewerUserId": student.sub}); code != http.StatusForbidden {
			t.Errorf("vé xem cho người khác: %d %v", code, b)
		}
		code, b = h.do(admin, http.MethodPost, "/v1/sessions/"+id+"/view-tickets", map[string]any{"viewerUserId": admin.sub})
		if code != http.StatusCreated || b["mode"] != "VIEW" {
			t.Fatalf("vé xem của ADMIN: %d %v", code, b)
		}
		sid := uuid.MustParse(id)
		h.recorder.Output(sid, []byte("$ uname\r\nLinux\r\n"))
		if code, _ := h.do(admin, http.MethodPost, "/v1/sessions/"+id+"/terminate", map[string]any{"reason": "ADMIN"}); code != http.StatusOK {
			t.Fatal(code)
		}
		if err := h.recorder.Finish(ctx, sid); err != nil {
			t.Fatal(err)
		}
		if code, b := h.do(admin, http.MethodGet, "/v1/sessions/"+id+"/recording", nil); code != http.StatusOK || b["url"] == nil {
			t.Errorf("ADMIN đọc bản ghi: %d %v", code, b)
		}
		if code, _ := h.do(student, http.MethodGet, "/v1/sessions/"+id+"/recording", nil); code != http.StatusForbidden {
			t.Errorf("học viên đọc bản ghi: %d", code)
		}
	})

	t.Run("FR-001 lọc, sắp theo hàng đợi và CPU, phân trang, UTC", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		var ids []string
		for i := range 6 {
			// Mỗi người một phiên chưa kết thúc cho mỗi độ ưu tiên, trừ LAB_CI: phòng thử tạo nhiều phiên bằng LAB_CI.
			extra := map[string]any{"priority": "LAB_CI"}
			switch i {
			case 0:
				extra["priority"] = "PRACTICE"
			case 5:
				extra["priority"] = "EXAM"
			}
			code, b := h.do(admin, http.MethodPost, "/v1/sessions", adminSessionBody(admin.sub, extra), "Idempotency-Key", newKey())
			if code != http.StatusAccepted {
				t.Fatalf("tạo phiên %d: %d %v", i, code, b)
			}
			ids = append(ids, b["id"].(string))
			h.clock.advance(time.Second)
		}
		_, b := h.do(admin, http.MethodGet, "/v1/sessions?size=100", nil)
		if num(b, "total") != 6 {
			t.Fatalf("mặc định trả phiên chưa kết thúc: %v", b)
		}

		code, b := h.do(admin, http.MethodGet, "/v1/sessions?sort=queuePosition&size=2", nil)
		items, _ := b["items"].([]any)
		if code != http.StatusOK || num(b, "total") != 6 || len(items) != 2 {
			t.Fatalf("trang đầu: %d %v", code, b)
		}
		// Hai phiên chờ: EXAM trước LAB_CI (BR-M1.4); phiên không chờ xếp sau.
		first, second := items[0].(map[string]any), items[1].(map[string]any)
		if first["id"] != ids[5] || num(first, "queuePosition") != 1 || second["id"] != ids[4] || num(second, "queuePosition") != 2 {
			t.Errorf("sắp theo hàng đợi: %v", items)
		}
		_, b3 := h.do(admin, http.MethodGet, "/v1/sessions?sort=queuePosition&size=2&page=1", nil)
		if it := b3["items"].([]any); len(it) != 2 || it[0].(map[string]any)["queuePosition"] != nil {
			t.Errorf("phiên không chờ xếp sau: %v", it)
		}
		// Trang sau nối tiếp trang trước theo createdAt giảm dần, không trùng, không sót.
		seen := map[string]bool{}
		var order []string
		for page := 0; page < 3; page++ {
			_, pb := h.do(admin, http.MethodGet, fmt.Sprintf("/v1/sessions?size=2&page=%d", page), nil)
			for _, it := range pb["items"].([]any) {
				id := it.(map[string]any)["id"].(string)
				if seen[id] {
					t.Errorf("phiên %s lặp lại ở trang %d", id, page)
				}
				seen[id] = true
				order = append(order, id)
			}
		}
		if len(order) != 6 || order[0] != ids[5] || order[5] != ids[0] {
			t.Errorf("phân trang createdAt giảm dần: %v, tạo theo thứ tự %v", order, ids)
		}
		if code, _ := h.do(admin, http.MethodGet, "/v1/sessions?sort=cpu&phase=TERMINATED", nil); code != http.StatusBadRequest {
			t.Errorf("sắp CPU kèm pha đã kết thúc: %d", code)
		}
		if first["profile"] != "small" || first["image"] != "img/lab:1" || first["quotaAccountRef"] != "demo:admin" ||
			!strings.HasSuffix(first["createdAt"].(string), "Z") {
			t.Errorf("trường quản trị: %v", first)
		}

		code, b = h.do(admin, http.MethodGet, "/v1/sessions?phase=PENDING&phase=READY&priority=EXAM", nil)
		items, _ = b["items"].([]any)
		if code != http.StatusOK || len(items) != 1 || items[0].(map[string]any)["id"] != ids[5] {
			t.Errorf("lọc pha, độ ưu tiên: %d %v", code, b)
		}
		if code, b := h.do(admin, http.MethodGet, "/v1/sessions?ownerUserId="+student.sub, nil); code != http.StatusOK || num(b, "total") != 0 {
			t.Errorf("lọc người dùng: %d %v", code, b)
		}
		if code, _ := h.do(admin, http.MethodGet, "/v1/sessions?size=101", nil); code != http.StatusBadRequest {
			t.Errorf("size quá 100: %d", code)
		}

		// CPU: phiên đang chạy dùng CPU khác nhau qua hai lần lấy mẫu; phiên chạy nhiều nhất đứng đầu.
		ready := map[string]string{}
		for _, id := range ids {
			if s, err := store.GetSession(ctx, h.store.Pool, uuid.MustParse(id)); err == nil && s.Phase == store.PhaseReady {
				ready[id] = *s.ContainerID
			}
		}
		if len(ready) < 2 {
			t.Fatalf("cần ít nhất hai phiên chạy, có %d", len(ready))
		}
		h.svc.SampleResources(ctx)
		var hot string
		k := uint64(1)
		for id, handle := range ready {
			h.drv.AddCPU(handle, k*1_500_000_000)
			if k == 1 {
				hot = id
			}
			k = 0
		}
		h.clock.advance(15 * time.Second)
		h.svc.SampleResources(ctx)
		_, b = h.do(admin, http.MethodGet, "/v1/sessions?sort=cpu", nil)
		items, _ = b["items"].([]any)
		top := items[0].(map[string]any)
		if top["id"] != hot || num(top, "cpuRatio") < 0.09 || num(top, "cpuRatio") > 0.11 || top["memoryBytes"] == nil {
			t.Errorf("sắp theo CPU: đầu là %v, mong %s", top, hot)
		}
		last := items[len(items)-1].(map[string]any)
		if last["cpuRatio"] != nil {
			t.Errorf("phiên chưa có mẫu phải xếp sau: %v", last)
		}
	})

	t.Run("FR-003 trạng thái máy phiên, sức chứa theo mức, mất kết nối", func(t *testing.T) {
		h := newHarness(t, pg, 4*slot)
		for range 2 {
			h.do(admin, http.MethodPost, "/v1/sessions", adminSessionBody(admin.sub, map[string]any{"priority": "LAB_CI"}), "Idempotency-Key", newKey())
		}
		h.waitPhases(map[string]int{"READY": 2})
		// Phiên đang dựng thuộc danh sách mặc định và được đếm là đang chạy.
		h.drv.SetProvisionDelay(time.Hour)
		h.do(admin, http.MethodPost, "/v1/sessions", adminSessionBody(admin.sub, map[string]any{"priority": "LAB_CI"}), "Idempotency-Key", newKey())
		h.waitPhases(map[string]int{"READY": 2, "PROVISIONING": 1})
		code, b := h.do(admin, http.MethodGet, "/v1/lab", nil)
		if num(b, "runningSessions") != 3 {
			t.Errorf("runningSessions gồm PROVISIONING: %v", b)
		}
		h.do(admin, http.MethodPost, "/v1/sessions/"+h.waitPhases(map[string]int{"READY": 2, "PROVISIONING": 1})["items"].([]any)[0].(map[string]any)["id"].(string)+"/terminate", map[string]any{"reason": "ADMIN"})
		h.drv.SetProvisionDelay(0)
		h.waitPhases(map[string]int{"READY": 2})
		code, b = h.do(admin, http.MethodGet, "/v1/lab", nil)
		if code != http.StatusOK || b["connected"] != true || num(b, "runningSessions") != 2 || num(b, "pendingSessions") != 0 ||
			num(b, "memoryTotalBytes") != 4*slot || b["lostSince"] != nil || !strings.HasSuffix(fmt.Sprint(b["lastSeenAt"]), "Z") {
			t.Fatalf("getLabStatus: %d %v", code, b)
		}
		profiles, _ := b["profiles"].([]any)
		if len(profiles) != 2 || profiles[0].(map[string]any)["profile"] != "small" || profiles[1].(map[string]any)["profile"] != "medium" {
			t.Errorf("profiles theo thứ tự enum: %v", profiles)
		}
		var small map[string]any
		for _, p := range profiles {
			if p.(map[string]any)["profile"] == "small" {
				small = p.(map[string]any)
			}
		}
		if small == nil || num(small, "slotMemoryBytes") != slot || num(small, "totalSlots") != 4 || num(small, "usedSlots") != 2 ||
			num(small, "freeSlots") != 2 || num(small, "reservedSlots") != 0 {
			t.Errorf("sức chứa small: %v", small)
		}

		// Đặt trước đang giữ chỗ làm giảm chỗ trống.
		start := h.clock.now().Add(5 * time.Minute).Truncate(time.Minute)
		h.mustReserve(reservationBody("exam:lab", "class:lab", 1, start, time.Hour))
		_, b = h.do(admin, http.MethodGet, "/v1/lab", nil)
		for _, p := range b["profiles"].([]any) {
			if pm := p.(map[string]any); pm["profile"] == "small" && (num(pm, "reservedSlots") != 1 || num(pm, "freeSlots") != 1) {
				t.Errorf("sau đặt trước: %v", pm)
			}
		}

		h.drv.SetMemory(0, errors.New("mất kết nối"))
		h.clock.advance(50 * time.Second)
		h.svc.RefreshMemory(ctx)
		_, b = h.do(admin, http.MethodGet, "/v1/lab", nil)
		if b["connected"] != false || b["lostSince"] == nil || num(b, "availableMemoryBytes") != 0 {
			t.Errorf("mất kết nối: %v", b)
		}
		// lostSince bằng lostAt (ended_at) của phiên chuyển LOST.
		_, ls := h.do(admin, http.MethodGet, "/v1/sessions?phase=LOST", nil)
		lostItems, _ := ls["items"].([]any)
		lostSince, _ := time.Parse(time.RFC3339Nano, b["lostSince"].(string))
		for _, it := range lostItems {
			ended, _ := time.Parse(time.RFC3339Nano, it.(map[string]any)["endedAt"].(string))
			if d := ended.Sub(lostSince); d > time.Millisecond || d < -time.Millisecond {
				t.Errorf("lostSince %v khác lostAt của phiên %v", lostSince, ended)
			}
		}
		if len(lostItems) != 2 {
			t.Errorf("phiên LOST: %v", ls)
		}
	})

	t.Run("FR-002 liệt kê đặt trước theo khoảng, giới hạn 92 ngày", func(t *testing.T) {
		h := newHarness(t, pg, 8*slot)
		base := h.clock.now().Add(24 * time.Hour).Truncate(time.Hour)
		h.mustReserve(reservationBody("exam:a", "class:a", 1, base, time.Hour))
		h.mustReserve(reservationBody("exam:b", "class:a", 1, base.Add(48*time.Hour), time.Hour))
		cancelled := h.mustReserve(reservationBody("exam:c", "class:a", 1, base.Add(2*time.Hour), time.Hour))
		if code, _ := h.do(learning, http.MethodDelete, "/v1/reservations/"+cancelled, nil); code/100 != 2 {
			t.Fatal(code)
		}
		q := func(from, to time.Time) (int, map[string]any) {
			return h.do(admin, http.MethodGet, "/v1/reservations?from="+from.UTC().Format(time.RFC3339)+"&to="+to.UTC().Format(time.RFC3339), nil)
		}
		code, b := q(base.Add(30*time.Minute), base.Add(24*time.Hour))
		items, _ := b["items"].([]any)
		if code != http.StatusOK || len(items) != 1 || items[0].(map[string]any)["reservationRef"] != "exam:a" {
			t.Errorf("khung giao nhau, bỏ đặt trước đã hủy: %d %v", code, b)
		}
		code, b = q(base.Add(-time.Hour), base.Add(72*time.Hour))
		items, _ = b["items"].([]any)
		if code != http.StatusOK || len(items) != 2 || items[0].(map[string]any)["reservationRef"] != "exam:a" {
			t.Errorf("sắp theo giờ bắt đầu: %d %v", code, b)
		}
		if code, _ := h.do(learning, http.MethodGet, "/v1/reservations?from="+base.Format(time.RFC3339)+"&to="+base.Add(time.Hour).Format(time.RFC3339), nil); code != http.StatusOK {
			t.Errorf("scope runtime.reservations.write: %d", code)
		}
		// Biên: kết thúc đúng lúc from, bắt đầu đúng lúc to đều không giao.
		if _, b := q(base.Add(time.Hour), base.Add(48*time.Hour)); len(b["items"].([]any)) != 0 {
			t.Errorf("biên khoảng: %v", b)
		}
		// Kỳ thi đóng sớm: khung giờ tính tới lúc đóng.
		if _, err := h.store.Pool.Exec(ctx, `UPDATE reservations SET closed_at = $1 WHERE reservation_ref = 'exam:a'`, base.Add(10*time.Minute)); err != nil {
			t.Fatal(err)
		}
		if _, b := q(base.Add(30*time.Minute), base.Add(24*time.Hour)); len(b["items"].([]any)) != 0 {
			t.Errorf("đặt trước đóng sớm: %v", b)
		}
		for _, r := range [][2]time.Time{{base, base}, {base, base.Add(93 * 24 * time.Hour)}} {
			if code, _ := q(r[0], r[1]); code != http.StatusBadRequest {
				t.Errorf("khoảng %v: %d", r, code)
			}
		}
	})
}
