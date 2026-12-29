-- Migration V8: Tín hiệu gian lận, biên bản xử lý vi phạm, yêu cầu phúc khảo và bảng hỗ trợ dò DUAL_IP / COMMAND_SIMILARITY (L09-L14, Issue #48).

CREATE TABLE IF NOT EXISTS cheating_signals (
    id UUID PRIMARY KEY,
    exam_id UUID NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    attempt_id UUID NOT NULL REFERENCES learning_attempts(attempt_id) ON DELETE CASCADE,
    signal_type VARCHAR(32) NOT NULL,
    evidence JSONB NOT NULL DEFAULT '{}'::jsonb,
    detected_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_cheating_signals_exam_detected
    ON cheating_signals(exam_id, detected_at DESC);
CREATE INDEX IF NOT EXISTS idx_cheating_signals_exam_user
    ON cheating_signals(exam_id, user_id);

CREATE TABLE IF NOT EXISTS incident_reports (
    id UUID PRIMARY KEY,
    exam_id UUID NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    attempt_id UUID NOT NULL REFERENCES learning_attempts(attempt_id) ON DELETE CASCADE,
    cheating_signal_id UUID REFERENCES cheating_signals(id) ON DELETE SET NULL,
    status VARCHAR(32) NOT NULL,
    proposed_conclusion VARCHAR(32),
    proposed_reason TEXT,
    proposed_by UUID,
    conclusion VARCHAR(32),
    reason TEXT,
    previous_score NUMERIC(10, 2),
    decided_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_incident_reports_exam_created
    ON incident_reports(exam_id, created_at DESC);

CREATE TABLE IF NOT EXISTS regrade_requests (
    id UUID PRIMARY KEY,
    exam_id UUID NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    attempt_id UUID NOT NULL REFERENCES learning_attempts(attempt_id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    step_id VARCHAR(128),
    student_reason TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    ta_comment TEXT,
    ta_user_id UUID,
    old_score NUMERIC(10, 2),
    new_score NUMERIC(10, 2),
    decision_reason TEXT,
    resolved_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMPTZ,
    CONSTRAINT uk_regrade_requests_exam_user UNIQUE (exam_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_regrade_requests_exam_created
    ON regrade_requests(exam_id, created_at DESC);

CREATE TABLE IF NOT EXISTS exam_terminal_connections (
    id BIGSERIAL PRIMARY KEY,
    exam_id UUID NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    attempt_id UUID NOT NULL REFERENCES learning_attempts(attempt_id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    client_ip VARCHAR(128) NOT NULL,
    connected_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_exam_terminal_conn_attempt
    ON exam_terminal_connections(attempt_id, connected_at DESC);

CREATE TABLE IF NOT EXISTS exam_terminal_commands (
    id BIGSERIAL PRIMARY KEY,
    exam_id UUID NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    attempt_id UUID NOT NULL REFERENCES learning_attempts(attempt_id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    normalized_line TEXT NOT NULL,
    entered_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_exam_terminal_cmd_exam_user
    ON exam_terminal_commands(exam_id, user_id, id DESC);
