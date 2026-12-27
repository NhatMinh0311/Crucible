-- Migration V7: Bảng lịch sử thay đổi tham số hệ thống của M3 (P04, AC-P1.3, BR-M3.23, Issue #46).

CREATE TABLE IF NOT EXISTS settings_history (
    id BIGSERIAL PRIMARY KEY,
    key VARCHAR(64) NOT NULL REFERENCES settings(key) ON DELETE CASCADE,
    old_value NUMERIC(12, 4) NOT NULL,
    new_value NUMERIC(12, 4) NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    changed_by UUID NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_settings_history_key_changed
    ON settings_history(key, changed_at DESC, id DESC);
