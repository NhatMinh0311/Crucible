-- Outbox: thứ tự gửi theo thứ tự ghi và hẹn thử lại sự kiện không định tuyến được (review M1 16/12/2026).
-- position cấp lúc INSERT, sau khi transaction đã giữ khóa dòng sequence của subject, nên sự kiện cùng subject có
-- position tăng theo sequence; created_at là thời điểm bắt đầu transaction nên không dùng để sắp được (SES-S5).
ALTER TABLE crucible_outbox ADD COLUMN position bigserial;
-- next_attempt_at: broker trả lại sự kiện vì chưa có hàng đợi nào nhận (mandatory), giữ chưa gửi và thử lại sau (SES-S4).
-- attempts: số lần đã bị trả về; sự kiện chưa từng bị trả về được gửi trước để tồn đọng không chặn sự kiện mới.
ALTER TABLE crucible_outbox ADD COLUMN next_attempt_at timestamptz;
ALTER TABLE crucible_outbox ADD COLUMN attempts integer NOT NULL DEFAULT 0;
DROP INDEX crucible_outbox_unsent;
-- Khớp ORDER BY attempts > 0, position của relay: sự kiện chưa từng bị trả về đứng trước.
CREATE INDEX crucible_outbox_unsent ON crucible_outbox ((attempts > 0), position) WHERE sent_at IS NULL;
