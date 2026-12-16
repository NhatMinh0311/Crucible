package events_test

import (
	"context"
	"encoding/json"
	"log/slog"
	"strconv"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	amqp "github.com/rabbitmq/amqp091-go"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/testenv"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/trace"
)

func TestOutboxRelay(t *testing.T) {
	ctx := context.Background()
	s, err := store.Open(ctx, testenv.Postgres(t))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	amqpURL := testenv.RabbitMQ(t)

	conn, err := amqp.Dial(amqpURL)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	ch, _ := conn.Channel()
	if err := ch.ExchangeDeclare("crucible.events", amqp.ExchangeTopic, true, false, false, false, nil); err != nil {
		t.Fatal(err)
	}
	q, _ := ch.QueueDeclare("", false, true, true, false, nil)
	_ = ch.QueueBind(q.Name, "runtime.session.*", "crucible.events", false, nil)
	msgs, _ := ch.Consume(q.Name, "", true, true, false, false, nil)

	w := events.Writer{Source: "/crucible/runtime-api"}
	// ADR-0012: sự kiện mang traceparent của thao tác gây ra nó.
	tc, _ := trace.Parse("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
	tctx := trace.With(ctx, tc)
	err = s.InTx(ctx, func(tx pgx.Tx) error {
		for i := 0; i < 2; i++ {
			if _, err := w.Write(tctx, tx, events.SessionReady, "s-1", map[string]any{"sessionId": "s-1", "i": i}); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}

	r := &events.Relay{Pool: s.Pool, URL: amqpURL, Exchange: "crucible.events", Log: slog.Default()}
	n, err := r.RelayOnce(ctx)
	if err != nil || n != 2 {
		t.Fatalf("mong đợi gửi 2 sự kiện, gửi %d: %v", n, err)
	}
	defer r.Close()
	if n, _ := r.RelayOnce(ctx); n != 0 {
		t.Fatalf("sự kiện đã gửi không được gửi lại, gửi %d", n)
	}

	for want := int64(1); want <= 2; want++ {
		select {
		case m := <-msgs:
			if m.ContentType != "application/cloudevents+json" || m.Type != events.SessionReady || m.MessageId == "" ||
				m.RoutingKey != events.SessionReady || m.DeliveryMode != amqp.Persistent {
				t.Fatalf("thuộc tính message sai: %+v", m)
			}
			var env events.Envelope
			if err := json.Unmarshal(m.Body, &env); err != nil {
				t.Fatal(err)
			}
			if env.SpecVersion != "1.0" || env.Subject != "s-1" || env.Sequence != want || env.Source != "/crucible/runtime-api" ||
				env.Traceparent != tc.String() {
				t.Fatalf("envelope sai: %+v", env)
			}
		case <-time.After(10 * time.Second):
			t.Fatal("không nhận được sự kiện")
		}
	}
}

// Kiểm thử hồi quy của lượt review toàn bộ M1 (16/12/2026) cho relay.
func TestRelayRegressions(t *testing.T) {
	ctx := context.Background()
	s, err := store.Open(ctx, testenv.Postgres(t))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	amqpURL := testenv.RabbitMQ(t)
	conn, err := amqp.Dial(amqpURL)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	ch, _ := conn.Channel()
	w := events.Writer{Source: "/crucible/runtime-api"}
	write := func(tx pgx.Tx, subject string) {
		if _, err := w.Write(ctx, tx, events.SessionFailed, subject, map[string]any{"sessionId": subject}); err != nil {
			t.Fatal(err)
		}
	}
	receive := func(msgs <-chan amqp.Delivery) events.Envelope {
		select {
		case m := <-msgs:
			var env events.Envelope
			_ = json.Unmarshal(m.Body, &env)
			return env
		case <-time.After(10 * time.Second):
			t.Fatal("không nhận được sự kiện")
		}
		return events.Envelope{}
	}

	t.Run("SES-S4 sự kiện chưa có hàng đợi nhận không bị đánh dấu đã gửi", func(t *testing.T) {
		const exchange = "crucible.events.s4"
		if err := ch.ExchangeDeclare(exchange, amqp.ExchangeTopic, true, false, false, false, nil); err != nil {
			t.Fatal(err)
		}
		if err := s.InTx(ctx, func(tx pgx.Tx) error { write(tx, "s4"); return nil }); err != nil {
			t.Fatal(err)
		}
		r := &events.Relay{Pool: s.Pool, URL: amqpURL, Exchange: exchange, ReturnRetry: time.Second, Log: slog.Default()}
		defer r.Close()
		if n, err := r.RelayOnce(ctx); err != nil || n != 0 {
			t.Fatalf("chưa có hàng đợi nhận mà báo đã gửi %d: %v", n, err)
		}
		q, _ := ch.QueueDeclare("", false, true, true, false, nil)
		_ = ch.QueueBind(q.Name, "runtime.session.*", exchange, false, nil)
		msgs, _ := ch.Consume(q.Name, "", true, true, false, false, nil)
		time.Sleep(1500 * time.Millisecond)
		if n, err := r.RelayOnce(ctx); err != nil || n != 1 {
			t.Fatalf("lần thử lại gửi %d: %v", n, err)
		}
		if env := receive(msgs); env.Subject != "s4" {
			t.Fatalf("sự kiện nhận được: %+v", env)
		}
	})

	t.Run("SES-S4 tồn đọng sự kiện chưa có hàng đợi nhận không chặn sự kiện mới", func(t *testing.T) {
		const exchange = "crucible.events.c2"
		if err := ch.ExchangeDeclare(exchange, amqp.ExchangeTopic, true, false, false, false, nil); err != nil {
			t.Fatal(err)
		}
		q, _ := ch.QueueDeclare("", false, true, true, false, nil)
		_ = ch.QueueBind(q.Name, "runtime.session.*", exchange, false, nil)
		msgs, _ := ch.Consume(q.Name, "", true, true, false, false, nil)
		if _, err := s.Pool.Exec(ctx, `UPDATE crucible_outbox SET sent_at = now() WHERE sent_at IS NULL`); err != nil {
			t.Fatal(err)
		}
		// 10 sự kiện không có hàng đợi nhận, lô 2: sau các lượt đầu chúng đều đến hạn thử lại cùng lúc.
		if err := s.InTx(ctx, func(tx pgx.Tx) error {
			for i := range 10 {
				if _, err := w.Write(ctx, tx, events.TerminalConnected, "c2-"+strconv.Itoa(i), map[string]any{}); err != nil {
					return err
				}
			}
			return nil
		}); err != nil {
			t.Fatal(err)
		}
		r := &events.Relay{Pool: s.Pool, URL: amqpURL, Exchange: exchange, Batch: 2, ReturnRetry: time.Second, Log: slog.Default()}
		defer r.Close()
		for range 5 {
			if _, err := r.RelayOnce(ctx); err != nil {
				t.Fatal(err)
			}
		}
		time.Sleep(1500 * time.Millisecond)
		if err := s.InTx(ctx, func(tx pgx.Tx) error { write(tx, "c2-moi"); return nil }); err != nil {
			t.Fatal(err)
		}
		if n, err := r.RelayOnce(ctx); err != nil || n != 1 {
			t.Fatalf("sự kiện mới phải được gửi ngay ở lượt đầu, gửi %d: %v", n, err)
		}
		if env := receive(msgs); env.Subject != "c2-moi" {
			t.Fatalf("sự kiện nhận được: %+v", env)
		}
	})

	t.Run("SES-S5 sự kiện cùng subject gửi theo thứ tự sequence", func(t *testing.T) {
		const exchange = "crucible.events.s5"
		if err := ch.ExchangeDeclare(exchange, amqp.ExchangeTopic, true, false, false, false, nil); err != nil {
			t.Fatal(err)
		}
		q, _ := ch.QueueDeclare("", false, true, true, false, nil)
		_ = ch.QueueBind(q.Name, "runtime.session.*", exchange, false, nil)
		msgs, _ := ch.Consume(q.Name, "", true, true, false, false, nil)
		// Transaction bắt đầu trước (created_at nhỏ hơn) nhưng ghi sự kiện sau nên nhận sequence lớn hơn.
		early, err := s.Pool.Begin(ctx)
		if err != nil {
			t.Fatal(err)
		}
		defer func() { _ = early.Rollback(ctx) }()
		if _, err := early.Exec(ctx, `SELECT 1`); err != nil {
			t.Fatal(err)
		}
		time.Sleep(50 * time.Millisecond)
		if err := s.InTx(ctx, func(tx pgx.Tx) error { write(tx, "s5"); return nil }); err != nil {
			t.Fatal(err)
		}
		write(early, "s5")
		if err := early.Commit(ctx); err != nil {
			t.Fatal(err)
		}
		r := &events.Relay{Pool: s.Pool, URL: amqpURL, Exchange: exchange, Log: slog.Default()}
		defer r.Close()
		if _, err := r.RelayOnce(ctx); err != nil {
			t.Fatal(err)
		}
		first, second := receive(msgs), receive(msgs)
		if first.Sequence != 1 || second.Sequence != 2 {
			t.Fatalf("thứ tự sequence nhận được: %d, %d", first.Sequence, second.Sequence)
		}
	})
}
