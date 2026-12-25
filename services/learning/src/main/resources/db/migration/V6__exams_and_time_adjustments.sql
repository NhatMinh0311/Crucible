-- Migration V6: Hệ thống tham số M3 (mặc định), bảng kỳ thi (exams), bù/cộng giờ thi (exam_time_adjustments)
-- và mở rộng cột variant_values (learning_attempts), capabilities (published_labs) (L04-L06, L16, Issue #45).

CREATE TABLE settings (
    key VARCHAR(64) PRIMARY KEY,
    value NUMERIC(12, 4) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_by UUID
);

INSERT INTO settings (key, value) VALUES
    ('exam.maxDurationMinutes', 180),
    ('exam.autoCompensationMaxMinutes', 15),
    ('exam.extraTimeMaxMinutes', 30),
    ('exam.waitingRoomMinutes', 15),
    ('regrade.defaultWindowDays', 7);

CREATE TABLE exams (
    id UUID PRIMARY KEY,
    class_id UUID NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    lab_id UUID NOT NULL,
    version_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    start_time TIMESTAMPTZ NOT NULL,
    end_time TIMESTAMPTZ NOT NULL,
    entry_deadline TIMESTAMPTZ NOT NULL,
    feedback_mode VARCHAR(32) NOT NULL,
    hints_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    reservation_id UUID,
    reservation_ref VARCHAR(96) NOT NULL UNIQUE,
    reserved_slots INT NOT NULL DEFAULT 0,
    shortfall_slots INT NOT NULL DEFAULT 0,
    shortfall_reason VARCHAR(64),
    max_duration_minutes INT NOT NULL,
    auto_compensation_max_minutes INT NOT NULL,
    extra_time_max_minutes INT NOT NULL,
    waiting_room_minutes INT NOT NULL,
    regrade_window_days INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_exams_class_start ON exams(class_id, start_time DESC);
CREATE INDEX idx_exams_status_start ON exams(status, start_time);
CREATE INDEX idx_exams_status_end ON exams(status, end_time);

CREATE TABLE exam_time_adjustments (
    id UUID PRIMARY KEY,
    exam_id UUID NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    adjustment_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    minutes INT NOT NULL,
    duration_seconds INT NOT NULL DEFAULT 0,
    reason TEXT NOT NULL,
    proposed_by UUID,
    approved_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at TIMESTAMPTZ
);

CREATE INDEX idx_exam_time_adjustments_exam_user ON exam_time_adjustments(exam_id, user_id, status);
CREATE INDEX idx_exam_time_adjustments_exam_created ON exam_time_adjustments(exam_id, created_at DESC);

UPDATE learning_attempts
    SET variant_values = '{}'::jsonb
    WHERE variant_values IS NULL;

ALTER TABLE learning_attempts
    ALTER COLUMN variant_values SET DEFAULT '{}'::jsonb,
    ALTER COLUMN variant_values SET NOT NULL;

ALTER TABLE published_labs
    ADD COLUMN IF NOT EXISTS capabilities JSONB NOT NULL DEFAULT '[]'::jsonb;
