package settings

import (
	"context"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// BR-M1.27: lượt làm mới ở nền đọc giá trị cũ trước khi một lần sửa commit không được ghi đè giá trị mới.
func TestRefreshDoesNotOverwriteUpdate(t *testing.T) {
	ctx := context.Background()
	st, err := store.Open(ctx, testenv.FreshDatabase(t, testenv.Postgres(t)))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(st.Close)
	now := time.Date(2026, 12, 17, 3, 0, 0, 0, time.UTC)
	s := &Store{Pool: st.Pool, Now: func() time.Time { return now }}
	t.Cleanup(s.Wait)
	if err := s.Load(ctx); err != nil {
		t.Fatal(err)
	}
	// Lượt làm mới đọc xong CSDL (chưa có dòng nào) thì đúng lúc đó một lần sửa commit và ghi bộ nhớ đệm.
	s.afterLoad = func() {
		s.afterLoad = nil
		if _, err := s.Update(ctx, "queue.timeoutMinutes", 30, uuid.New()); err != nil {
			t.Error(err)
		}
	}
	now = now.Add(31 * time.Second)
	s.Get(ctx)
	s.Wait()
	if got := s.Get(ctx).QueueTimeout; got != 30*time.Minute {
		t.Errorf("lượt làm mới ghi đè giá trị vừa sửa: %v", got)
	}
}

// Review PR #91: Get chạy song song với Close lúc dừng không làm panic (wg.Go song song với wg.Wait).
func TestGetDuringClose(t *testing.T) {
	ctx := context.Background()
	st, err := store.Open(ctx, testenv.FreshDatabase(t, testenv.Postgres(t)))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(st.Close)
	var now atomic.Int64
	s := &Store{Pool: st.Pool, TTL: time.Nanosecond, Now: func() time.Time { return time.Unix(0, now.Add(1)) }}
	done := make(chan struct{})
	go func() {
		defer close(done)
		for range 20000 {
			s.Get(ctx)
		}
	}()
	time.Sleep(time.Millisecond)
	s.Close()
	<-done
	s.Close()
}
