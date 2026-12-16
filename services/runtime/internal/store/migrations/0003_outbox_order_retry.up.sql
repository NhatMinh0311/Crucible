-- Outbox: thứ tự gửi theo thứ tự ghi và hẹn thử lại sự kiện không định tuyến được (review M1 16/12/2026).
-- position cấp lúc INSERT, sau khi transaction đã giữ khóa dòng sequence của subject, nên sự kiện cùng subject có
-- position tăng theo sequence; created_at là thời điểm bắt đầu transaction nên không dùng để sắp được (SES-S5).
ALTER TABLE crucible_outbox ADD COLUMN position bigserial;
-- next_attempt_at: broker trả lại sự kiện vì chưa có hàng đợi nào nhận (mandatory), giữ chưa gửi và thử lại sau (SES-S4).
ALTER TABLE crucible_outbox ADD COLUMN next_attempt_at timestamptz;
DROP INDEX crucible_outbox_unsent;
CREATE INDEX crucible_outbox_unsent ON crucible_outbox (position) WHERE sent_at IS NULL;
