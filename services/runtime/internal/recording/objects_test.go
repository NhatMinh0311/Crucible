package recording

import (
	"bytes"
	"context"
	"io"
	"runtime"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

// T003: kho đối tượng S3 với SeaweedFS thật (cùng phiên bản với deploy/compose.yaml).
func TestS3Objects(t *testing.T) {
	ep := testenv.SeaweedFS(t)
	ctx := context.Background()
	var s *S3
	var err error
	for deadline := time.Now().Add(60 * time.Second); ; time.Sleep(time.Second) {
		if s, err = NewS3(ctx, ep, "recordings", testenv.SeaweedAccessKey, testenv.SeaweedSecretKey); err == nil || time.Now().After(deadline) {
			break
		}
	}
	if err != nil {
		t.Fatal(err)
	}
	if err := s.Put(ctx, "recordings/a/000001.part", strings.NewReader("b\n"), 2); err != nil {
		t.Fatal(err)
	}
	if err := s.Put(ctx, "recordings/a/000000.part", bytes.NewReader([]byte("a\n")), -1); err != nil {
		t.Fatal(err)
	}
	keys, err := s.List(ctx, "recordings/a/")
	if err != nil || !slices.Equal(keys, []string{"recordings/a/000000.part", "recordings/a/000001.part"}) {
		t.Fatalf("List: %v %v", keys, err)
	}
	rc, err := s.Get(ctx, "recordings/a/000001.part")
	if err != nil {
		t.Fatal(err)
	}
	b, _ := io.ReadAll(rc)
	_ = rc.Close()
	if string(b) != "b\n" {
		t.Errorf("Get: %q", b)
	}
	if _, err := s.Get(ctx, "recordings/khong-co"); err != ErrNotFound {
		t.Errorf("Get đối tượng không có: %v", err)
	}
	if err := s.Delete(ctx, "recordings/a/000000.part"); err != nil {
		t.Fatal(err)
	}
	if keys, _ := s.List(ctx, "recordings/a/"); len(keys) != 1 {
		t.Errorf("sau Delete: %v", keys)
	}
	// Ghi theo luồng (kích thước chưa biết, như khi ghép bản ghi) không cấp phát bộ đệm hàng trăm MiB: runtime-api giới
	// hạn 256 MiB từng bị giết ở lần ghép thứ hai (review lại PR #81).
	var before, after runtime.MemStats
	runtime.GC()
	runtime.ReadMemStats(&before)
	for i := range 3 {
		if err := s.Put(ctx, "recordings/luong-"+string(rune('0'+i))+".cast", strings.NewReader(strings.Repeat("x", 3<<20)), -1); err != nil {
			t.Fatal(err)
		}
	}
	runtime.ReadMemStats(&after)
	if alloc := after.TotalAlloc - before.TotalAlloc; alloc > 96<<20 {
		t.Errorf("ba lần ghi theo luồng cấp phát %d MiB", alloc>>20)
	}
	// Bucket đã có thì NewS3 không lỗi.
	if _, err := NewS3(ctx, ep, "recordings", testenv.SeaweedAccessKey, testenv.SeaweedSecretKey); err != nil {
		t.Error(err)
	}
}
