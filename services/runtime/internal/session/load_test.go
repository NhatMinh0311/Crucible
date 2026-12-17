package session_test

import (
	"context"
	"sync"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

func (h *harness) count(where string) (n int, bytes int64) {
	h.t.Helper()
	err := h.store.Pool.QueryRow(context.Background(), `SELECT count(*), COALESCE(sum(capacity_bytes), 0)::bigint
		FROM sessions WHERE `+where).Scan(&n, &bytes)
	if err != nil {
		h.t.Fatal(err)
	}
	return
}

func TestLoad(t *testing.T) {
	pg := testenv.Postgres(t)
	ctx := context.Background()

	t.Run("SC-002 50 yêu cầu đồng thời với sức chứa 10 chỗ không vượt 10 phiên", func(t *testing.T) {
		h := newHarness(t, pg, 10*small)
		var wg, queues sync.WaitGroup
		for range 50 {
			wg.Go(func() {
				if _, err := h.create(req{}); err != nil {
					t.Error(err)
				}
				queues.Go(func() { h.svc.RunQueue(ctx) }) // vòng xếp hàng chạy chồng với tạo phiên
			})
		}
		wg.Wait()
		queues.Wait()
		h.settle()
		admitted, bytes := h.count(`phase IN ('PROVISIONING', 'READY', 'EXPIRING')`)
		pending, _ := h.count(`phase = 'PENDING'`)
		if admitted != 10 || pending != 40 || bytes > 10*small {
			t.Fatalf("cấp %d phiên (%d MiB), chờ %d", admitted, bytes>>20, pending)
		}
	})

	t.Run("SC-004 vòng xếp hàng với 200 phiên chờ dưới 200 ms", func(t *testing.T) {
		h := newHarness(t, pg, 10*small)
		for range 10 {
			h.mustCreate(req{priority: api.EXAM})
		}
		h.settle()
		for range 200 {
			h.mustCreate(req{priority: api.EXAM})
		}
		var worst time.Duration
		for range 5 {
			start := time.Now()
			h.svc.RunQueue(ctx)
			worst = max(worst, time.Since(start))
		}
		if pending, _ := h.count(`phase = 'PENDING'`); pending != 200 {
			t.Fatalf("còn %d phiên chờ", pending)
		}
		t.Logf("lượt xếp hàng chậm nhất %v", worst)
		if worst > 200*time.Millisecond {
			t.Fatalf("lượt xếp hàng %v, vượt 200 ms", worst)
		}
	})
}
