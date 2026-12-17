-- Nhật ký sự kiện của phiên (spec 018 FR-002): đọc outbox theo subject (mã phiên).
CREATE INDEX crucible_outbox_subject ON crucible_outbox (subject, sequence);
