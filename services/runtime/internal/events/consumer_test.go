package events_test

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"sync"
	"testing"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/prometheus/client_golang/prometheus/testutil"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	amqp "github.com/rabbitmq/amqp091-go"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
)

type received struct {
	mu   sync.Mutex
	seen []string
	fail map[string]int // số lần còn lỗi theo subject
}

func (r *received) handle(_ context.Context, _ pgx.Tx, e events.Incoming) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.fail[e.Subject] > 0 {
		r.fail[e.Subject]--
		return errors.New("lỗi tạm thời")
	}
	r.seen = append(r.seen, e.Subject+"#"+string(rune('0'+e.Sequence)))
	return nil
}

func (r *received) list() []string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return append([]string(nil), r.seen...)
}

func publish(t *testing.T, ch *amqp.Channel, id uuid.UUID, typ, subject string, seq int64) {
	t.Helper()
	body, _ := json.Marshal(map[string]any{"specversion": "1.0", "id": id, "source": "/test", "type": typ,
		"time": time.Now(), "subject": subject, "sequence": seq, "datacontenttype": "application/json", "data": map[string]any{}})
	if err := ch.PublishWithContext(context.Background(), "crucible.events", typ, false, false, amqp.Publishing{
		ContentType: "application/cloudevents+json", MessageId: id.String(), Type: typ, Body: body}); err != nil {
		t.Fatal(err)
	}
}

func eventually(t *testing.T, cond func() bool, what string) {
	t.Helper()
	deadline := time.Now().Add(10 * time.Second)
	for !cond() {
		if time.Now().After(deadline) {
			t.Fatalf("hết thời gian chờ: %s", what)
		}
		time.Sleep(20 * time.Millisecond)
	}
}

// CR-DOC-03 mục 5.2, spec 006 FR-019: loại trùng, thứ tự theo subject, thử lại rồi chuyển DLQ.
func TestConsumer(t *testing.T) {
	ctx := context.Background()
	s, err := store.Open(ctx, testenv.Postgres(t))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	amqpURL := testenv.RabbitMQ(t)

	r := &received{fail: map[string]int{"tam-thoi": 2, "hong-han": 100}}
	c := &events.Consumer{Pool: s.Pool, URL: amqpURL, Exchange: "crucible.events", Queue: "runtime.events",
		Delays:   []time.Duration{10 * time.Millisecond, 20 * time.Millisecond, 30 * time.Millisecond, 40 * time.Millisecond, 50 * time.Millisecond},
		Handlers: map[string]events.Handler{"content.lab.published": r.handle, "learning.exam.closed": r.handle},
		Log:      slog.Default()}
	bg, cancel := context.WithCancel(ctx)
	done := make(chan struct{})
	go func() { c.Run(bg); close(done) }()
	defer func() { cancel(); <-done }()
	eventually(t, c.Ready, "consumer sẵn sàng")

	conn, err := amqp.Dial(amqpURL)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	ch, _ := conn.Channel()

	t.Run("sự kiện trùng id chỉ xử lý một lần", func(t *testing.T) {
		id := uuid.New()
		publish(t, ch, id, "content.lab.published", "lab-a", 1)
		publish(t, ch, id, "content.lab.published", "lab-a", 1)
		publish(t, ch, uuid.New(), "content.lab.published", "lab-a", 2)
		eventually(t, func() bool { return len(r.list()) >= 2 }, "hai sự kiện")
		time.Sleep(200 * time.Millisecond)
		if got := r.list(); len(got) != 2 || got[0] != "lab-a#1" || got[1] != "lab-a#2" {
			t.Fatalf("%v", got)
		}
	})

	t.Run("sự kiện có sequence cũ hơn bị bỏ qua", func(t *testing.T) {
		before := len(r.list())
		publish(t, ch, uuid.New(), "learning.exam.closed", "exam-b", 5)
		eventually(t, func() bool { return len(r.list()) == before+1 }, "sequence 5")
		publish(t, ch, uuid.New(), "learning.exam.closed", "exam-b", 3)
		publish(t, ch, uuid.New(), "learning.exam.closed", "exam-b", 6)
		eventually(t, func() bool { return len(r.list()) == before+2 }, "sequence 6")
		time.Sleep(200 * time.Millisecond)
		if got := r.list(); got[len(got)-1] != "exam-b#6" || len(got) != before+2 {
			t.Fatalf("%v", got)
		}
	})

	t.Run("lỗi tạm thời được thử lại", func(t *testing.T) {
		publish(t, ch, uuid.New(), "content.lab.published", "tam-thoi", 1)
		eventually(t, func() bool {
			for _, x := range r.list() {
				if x == "tam-thoi#1" {
					return true
				}
			}
			return false
		}, "xử lý sau hai lần lỗi")
	})

	t.Run("lỗi quá năm lần thử lại thì chuyển runtime.events.dlq", func(t *testing.T) {
		before := testutil.ToFloat64(metrics.DeadLettered.WithLabelValues("runtime.events"))
		publish(t, ch, uuid.New(), "content.lab.published", "hong-han", 1)
		eventually(t, func() bool {
			q, err := ch.QueueDeclarePassive("runtime.events.dlq", true, false, false, false, amqp.Table{"x-queue-type": "quorum"})
			return err == nil && q.Messages == 1
		}, "tin trong DLQ")
		r.mu.Lock()
		left := r.fail["hong-han"]
		r.mu.Unlock()
		if attempts := 100 - left; attempts != 6 {
			t.Errorf("số lần xử lý %d, mong đợi 6 (1 lần đầu + 5 lần thử lại)", attempts)
		}
		if got := testutil.ToFloat64(metrics.DeadLettered.WithLabelValues("runtime.events")) - before; got != 1 {
			t.Errorf("spec 011 crucible_events_dead_lettered_total tăng %v, mong đợi 1", got)
		}
	})
}
