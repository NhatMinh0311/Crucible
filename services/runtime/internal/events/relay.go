package events

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	amqp "github.com/rabbitmq/amqp091-go"
)

// Relay chuyển sự kiện từ outbox lên exchange. Sự kiện chỉ được đánh dấu đã gửi sau khi broker xác nhận.
type Relay struct {
	Pool     *pgxpool.Pool
	URL      string
	Exchange string
	Interval time.Duration
	Batch    int
	// ReturnRetry là khoảng chờ trước lần gửi lại đầu tiên của sự kiện broker trả về vì chưa có hàng đợi nào nhận; mặc
	// định 1 phút, gấp đôi mỗi lần, tối đa 1 giờ. Sự kiện tạo quá 7 ngày (thời hạn giữ outbox, CR-DOC-03 mục 5.2) mà vẫn
	// bị trả về thì bị bỏ và ghi log.
	ReturnRetry time.Duration
	Log         *slog.Logger

	conn    *amqp.Connection
	ch      *amqp.Channel
	returns chan amqp.Return
}

// Run chuyển tiếp cho tới khi ctx kết thúc; mất kết nối thì kết nối lại ở chu kỳ sau.
func (r *Relay) Run(ctx context.Context) {
	r.defaults()
	t := time.NewTicker(r.Interval)
	defer t.Stop()
	defer r.close()
	for {
		for {
			n, err := r.RelayOnce(ctx)
			if err != nil {
				if ctx.Err() == nil {
					r.Log.Warn("chuyển tiếp outbox lỗi", "err", err)
				}
				r.close()
				break
			}
			if n < r.Batch {
				break
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-t.C:
		}
	}
}

func (r *Relay) defaults() {
	if r.Interval == 0 {
		r.Interval = time.Second
	}
	if r.Batch == 0 {
		r.Batch = 100
	}
	if r.ReturnRetry == 0 {
		r.ReturnRetry = time.Minute
	}
}

func (r *Relay) connect() error {
	if r.ch != nil && !r.ch.IsClosed() {
		return nil
	}
	r.close()
	conn, err := amqp.Dial(r.URL)
	if err != nil {
		return fmt.Errorf("kết nối RabbitMQ: %w", err)
	}
	ch, err := conn.Channel()
	if err != nil {
		_ = conn.Close()
		return fmt.Errorf("mở channel: %w", err)
	}
	if err := ch.ExchangeDeclare(r.Exchange, amqp.ExchangeTopic, true, false, false, false, nil); err != nil {
		_ = conn.Close()
		return fmt.Errorf("khai báo exchange: %w", err)
	}
	if err := ch.Confirm(false); err != nil {
		_ = conn.Close()
		return fmt.Errorf("bật publisher confirm: %w", err)
	}
	// Tin gửi với mandatory mà không hàng đợi nào nhận bị broker trả về (basic.return) trước khi xác nhận; không bắt
	// thì relay coi là đã gửi và sự kiện mất (review M1, SES-S4).
	r.returns = ch.NotifyReturn(make(chan amqp.Return, r.Batch))
	r.conn, r.ch = conn, ch
	return nil
}

// Close đóng kết nối tới broker.
func (r *Relay) Close() { r.close() }

func (r *Relay) close() {
	if r.conn != nil {
		_ = r.conn.Close()
	}
	r.conn, r.ch = nil, nil
}

type pending struct {
	id      uuid.UUID
	typ     string
	payload []byte
}

// RelayOnce gửi một lô sự kiện; trả số sự kiện đã gửi.
func (r *Relay) RelayOnce(ctx context.Context) (int, error) {
	r.defaults()
	if err := r.connect(); err != nil {
		return 0, err
	}
	sent := 0
	err := pgx.BeginFunc(ctx, r.Pool, func(tx pgx.Tx) error {
		rows, err := tx.Query(ctx, `SELECT id, type, payload::text FROM crucible_outbox
			WHERE sent_at IS NULL AND (next_attempt_at IS NULL OR next_attempt_at <= now())
			ORDER BY attempts > 0, position LIMIT $1 FOR UPDATE SKIP LOCKED`, r.Batch)
		if err != nil {
			return err
		}
		batch, err := pgx.CollectRows(rows, func(row pgx.CollectableRow) (pending, error) {
			var p pending
			var payload string
			err := row.Scan(&p.id, &p.typ, &payload)
			p.payload = []byte(payload)
			return p, err
		})
		if err != nil || len(batch) == 0 {
			return err
		}
		confirms := make([]*amqp.DeferredConfirmation, 0, len(batch))
		ids := make([]uuid.UUID, 0, len(batch))
		for _, p := range batch {
			c, err := r.ch.PublishWithDeferredConfirmWithContext(ctx, r.Exchange, p.typ, true, false, amqp.Publishing{
				ContentType:     "application/cloudevents+json",
				ContentEncoding: "utf-8",
				MessageId:       p.id.String(),
				Type:            p.typ,
				DeliveryMode:    amqp.Persistent,
				Body:            p.payload,
			})
			if err != nil {
				return fmt.Errorf("gửi sự kiện %s: %w", p.id, err)
			}
			confirms = append(confirms, c)
			ids = append(ids, p.id)
		}
		waitCtx, cancel := context.WithTimeout(ctx, 5*time.Second)
		defer cancel()
		for _, c := range confirms {
			ok, err := c.WaitContext(waitCtx)
			if err != nil {
				return fmt.Errorf("chờ xác nhận của broker: %w", err)
			}
			if !ok {
				return errors.New("broker từ chối sự kiện")
			}
		}
		// basic.return tới trước basic.ack của cùng tin, nên sau khi mọi xác nhận đã về, các tin bị trả về đã nằm trong kênh.
		returned := map[string]bool{}
	drain:
		for {
			select {
			case ret, ok := <-r.returns:
				if !ok {
					// Kênh đóng cùng channel khi mất kết nối: không biết tin nào bị trả về, gửi lại cả lô ở lượt sau.
					return errors.New("channel đóng trước khi đọc xong tin bị trả về")
				}
				returned[ret.MessageId] = true
			default:
				break drain
			}
		}
		var delivered, retry []uuid.UUID
		for _, id := range ids {
			if returned[id.String()] {
				retry = append(retry, id)
			} else {
				delivered = append(delivered, id)
			}
		}
		if len(retry) > 0 {
			rows, err := tx.Query(ctx, `UPDATE crucible_outbox SET attempts = attempts + 1,
					next_attempt_at = now() + make_interval(secs => LEAST($2 * power(2, attempts), 3600)),
					sent_at = CASE WHEN created_at < now() - interval '7 days' THEN now() END
				WHERE id = ANY($1) RETURNING id, type, sent_at IS NOT NULL`, retry, r.ReturnRetry.Seconds())
			if err != nil {
				return err
			}
			dropped := 0
			for rows.Next() {
				var id uuid.UUID
				var typ string
				var gaveUp bool
				if err := rows.Scan(&id, &typ, &gaveUp); err != nil {
					rows.Close()
					return err
				}
				if gaveUp {
					dropped++
					r.Log.Error("bỏ sự kiện không có hàng đợi nhận sau 7 ngày", "id", id, "type", typ)
				}
			}
			rows.Close()
			if err := rows.Err(); err != nil {
				return err
			}
			r.Log.Warn("sự kiện chưa có hàng đợi nhận, thử lại sau", "count", len(retry)-dropped)
		}
		if _, err := tx.Exec(ctx, `UPDATE crucible_outbox SET sent_at = now() WHERE id = ANY($1)`, delivered); err != nil {
			return err
		}
		sent = len(delivered)
		return nil
	})
	return sent, err
}
