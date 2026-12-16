DROP INDEX crucible_outbox_unsent;
CREATE INDEX crucible_outbox_unsent ON crucible_outbox (created_at) WHERE sent_at IS NULL;
ALTER TABLE crucible_outbox DROP COLUMN attempts;
ALTER TABLE crucible_outbox DROP COLUMN next_attempt_at;
ALTER TABLE crucible_outbox DROP COLUMN position;
