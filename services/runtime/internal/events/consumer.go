package events

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"sync/atomic"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	amqp "github.com/rabbitmq/amqp091-go"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/trace"
)

// Kiểu sự kiện M1 nhận (CR-DOC-03 mục 5.1).
const (
	LabPublished = "content.lab.published"
	ExamClosed   = "learning.exam.closed"
)

// Incoming là sự kiện nhận được theo CloudEvents.
type Incoming struct {
	ID       uuid.UUID       `json:"id"`
	Type     string          `json:"type"`
	Subject  string          `json:"subject"`
	Sequence int64           `json:"sequence"`
	Time     time.Time       `json:"time"`
	Data     json.RawMessage `json:"data"`
}

// traceOf đọc traceparent của sự kiện (ADR-0012); thiếu, sai định dạng hoặc không phải chuỗi thì tạo mã truy vết mới,
// không làm sự kiện bị coi là hỏng.
func traceOf(body []byte) trace.Context {
	var v struct {
		Traceparent any `json:"traceparent"`
	}
	_ = json.Unmarshal(body, &v)
	tp, _ := v.Traceparent.(string)
	return trace.FromHeader(tp)
}

// Handler xử lý một sự kiện trong transaction ghi inbox; lỗi làm sự kiện được thử lại.
type Handler func(ctx context.Context, tx pgx.Tx, e Incoming) error

// Consumer nhận sự kiện từ hàng đợi quorum của M1 theo CR-DOC-03 mục 5.2: loại trùng bằng crucible_inbox, bỏ sự kiện
// cũ theo sequence của subject, lỗi thì thử lại theo Delays rồi chuyển hàng đợi <Queue>.dlq.
type Consumer struct {
	Pool     *pgxpool.Pool
	URL      string
	Exchange string
	Queue    string
	Handlers map[string]Handler
	// Delays là khoảng chờ trước mỗi lần thử lại; mặc định 1, 5, 30, 120, 600 giây.
	Delays   []time.Duration
	Prefetch int
	Log      *slog.Logger

	ready atomic.Bool
}

// errPoison là sự kiện không đọc được; chuyển thẳng DLQ.
var errPoison = errors.New("sự kiện không đúng định dạng")

// Ready cho biết consumer đã khai báo hàng đợi và đang nhận.
func (c *Consumer) Ready() bool { return c.ready.Load() }

// Run nhận sự kiện cho tới khi ctx kết thúc; mất kết nối thì kết nối lại sau 5 giây.
func (c *Consumer) Run(ctx context.Context) {
	// Chuỗi có sẵn giá trị 0: increase() của cảnh báo dead-letter không bỏ sót lần đầu sau khởi động (spec 011).
	metrics.DeadLettered.WithLabelValues(c.Queue)
	if c.Delays == nil {
		c.Delays = []time.Duration{time.Second, 5 * time.Second, 30 * time.Second, 2 * time.Minute, 10 * time.Minute}
	}
	if c.Prefetch == 0 {
		c.Prefetch = 16
	}
	if c.Log == nil {
		c.Log = slog.Default()
	}
	for ctx.Err() == nil {
		err := c.consume(ctx)
		c.ready.Store(false)
		if ctx.Err() != nil {
			return
		}
		c.Log.Warn("nhận sự kiện bị gián đoạn", "err", err)
		select {
		case <-ctx.Done():
		case <-time.After(5 * time.Second):
		}
	}
}

func (c *Consumer) consume(ctx context.Context) error {
	conn, err := amqp.Dial(c.URL)
	if err != nil {
		return fmt.Errorf("kết nối RabbitMQ: %w", err)
	}
	defer conn.Close()
	ch, err := conn.Channel()
	if err != nil {
		return fmt.Errorf("mở channel: %w", err)
	}
	dlq := c.Queue + ".dlq"
	if err := ch.ExchangeDeclare(c.Exchange, amqp.ExchangeTopic, true, false, false, false, nil); err != nil {
		return fmt.Errorf("khai báo exchange: %w", err)
	}
	if _, err := ch.QueueDeclare(dlq, true, false, false, false, amqp.Table{"x-queue-type": "quorum"}); err != nil {
		return fmt.Errorf("khai báo %s: %w", dlq, err)
	}
	if _, err := ch.QueueDeclare(c.Queue, true, false, false, false, amqp.Table{"x-queue-type": "quorum",
		"x-dead-letter-exchange": "", "x-dead-letter-routing-key": dlq}); err != nil {
		return fmt.Errorf("khai báo %s: %w", c.Queue, err)
	}
	for typ := range c.Handlers {
		if err := ch.QueueBind(c.Queue, typ, c.Exchange, false, nil); err != nil {
			return fmt.Errorf("gắn %s: %w", typ, err)
		}
	}
	if err := ch.Qos(c.Prefetch, 0, false); err != nil {
		return err
	}
	msgs, err := ch.Consume(c.Queue, "", false, false, false, false, nil)
	if err != nil {
		return fmt.Errorf("nhận từ %s: %w", c.Queue, err)
	}
	closed := conn.NotifyClose(make(chan *amqp.Error, 1))

	// Tin đang chờ thử lại được trả về broker khi kết nối đóng; các goroutine chờ dừng theo connCtx.
	var wg sync.WaitGroup
	defer wg.Wait()
	connCtx, cancel := context.WithCancel(ctx)
	defer cancel()
	c.ready.Store(true)
	for {
		select {
		case <-ctx.Done():
			return nil
		case e := <-closed:
			return fmt.Errorf("kết nối đóng: %v", e)
		case d, ok := <-msgs:
			if !ok {
				return errors.New("kênh nhận đóng")
			}
			c.deliver(connCtx, ch, d, &wg)
		}
	}
}

// retryHeader đếm số lần đã thử lại. Hàng đợi quorum của RabbitMQ 4 không tăng x-delivery-count khi nack kèm giao
// lại, nên consumer tự đếm bằng cách phát lại tin kèm header này.
const retryHeader = "x-crucible-retry"

func (c *Consumer) deliver(ctx context.Context, ch *amqp.Channel, d amqp.Delivery, wg *sync.WaitGroup) {
	// Xử lý sự kiện và log của lần xử lý tiếp tục mã truy vết của sự kiện.
	ctx = trace.With(ctx, traceOf(d.Body))
	err := c.process(ctx, d.Body)
	if err == nil {
		_ = d.Ack(false)
		return
	}
	attempt := retries(d.Headers)
	if errors.Is(err, errPoison) || attempt >= len(c.Delays) {
		c.Log.ErrorContext(ctx, "chuyển sự kiện vào DLQ", "queue", c.Queue, "type", d.Type, "messageId", d.MessageId,
			"attempts", attempt+1, "err", err)
		_ = d.Nack(false, false)
		metrics.DeadLettered.WithLabelValues(c.Queue).Inc()
		return
	}
	c.Log.WarnContext(ctx, "xử lý sự kiện lỗi, sẽ thử lại", "type", d.Type, "messageId", d.MessageId, "attempt", attempt+1, "err", err)
	delay := c.Delays[attempt]
	wg.Go(func() {
		select {
		case <-time.After(delay):
		case <-ctx.Done():
			return // tin chưa xác nhận được broker giao lại khi kết nối đóng
		}
		// Phát lại rồi mới xác nhận tin cũ: dừng giữa hai bước thì tin bị giao trùng và được inbox loại.
		err := ch.PublishWithContext(ctx, "", c.Queue, false, false, amqp.Publishing{
			Headers: amqp.Table{retryHeader: int64(attempt + 1)}, ContentType: d.ContentType,
			ContentEncoding: d.ContentEncoding, MessageId: d.MessageId, Type: d.Type, DeliveryMode: amqp.Persistent,
			Body: d.Body})
		if err != nil {
			_ = d.Nack(false, true)
			return
		}
		_ = d.Ack(false)
	})
}

// retries đọc số lần đã thử lại của tin.
func retries(h amqp.Table) int {
	switch v := h[retryHeader].(type) {
	case int64:
		return int(v)
	case int32:
		return int(v)
	case int:
		return v
	}
	return 0
}

func (c *Consumer) process(ctx context.Context, body []byte) error {
	var e Incoming
	if err := json.Unmarshal(body, &e); err != nil || e.ID == uuid.Nil {
		return fmt.Errorf("%w: %v", errPoison, err)
	}
	h, ok := c.Handlers[e.Type]
	if !ok {
		return nil
	}
	return pgx.BeginFunc(ctx, c.Pool, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `INSERT INTO crucible_inbox (event_id) VALUES ($1) ON CONFLICT DO NOTHING`, e.ID)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return nil // đã xử lý
		}
		if _, err := tx.Exec(ctx, `INSERT INTO crucible_inbox_sequence (subject, last_sequence) VALUES ($1, 0)
			ON CONFLICT DO NOTHING`, e.Subject); err != nil {
			return err
		}
		var last int64
		if err := tx.QueryRow(ctx, `SELECT last_sequence FROM crucible_inbox_sequence WHERE subject = $1 FOR UPDATE`,
			e.Subject).Scan(&last); err != nil {
			return err
		}
		if e.Sequence <= last {
			return nil // sự kiện cũ hơn sự kiện đã xử lý của cùng subject
		}
		if err := h(ctx, tx, e); err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `UPDATE crucible_inbox_sequence SET last_sequence = $2 WHERE subject = $1`, e.Subject, e.Sequence)
		return err
	})
}
