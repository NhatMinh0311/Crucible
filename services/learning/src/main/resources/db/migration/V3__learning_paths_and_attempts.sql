-- Migration V3: Tạo bảng published_labs, learning_paths, learning_path_items và learning_attempts (L02, AC-L1.1, BR-M3.01)

CREATE TABLE IF NOT EXISTS published_labs (
    version_id UUID PRIMARY KEY,
    lab_id UUID NOT NULL,
    version INT NOT NULL,
    slug VARCHAR(128) NOT NULL,
    title VARCHAR(255) NOT NULL,
    max_score NUMERIC(10, 2) NOT NULL DEFAULT 100,
    step_count INT NOT NULL DEFAULT 1,
    image VARCHAR(255) NOT NULL,
    profile VARCHAR(32) NOT NULL DEFAULT 'small',
    published_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_published_labs_lab_id ON published_labs (lab_id, version DESC);

CREATE TABLE IF NOT EXISTS learning_paths (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id UUID NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_learning_paths_class UNIQUE (class_id)
);

CREATE TABLE IF NOT EXISTS learning_path_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    path_id UUID NOT NULL REFERENCES learning_paths(id) ON DELETE CASCADE,
    lab_id UUID NOT NULL,
    item_order INT NOT NULL,
    min_score NUMERIC(10, 2) NOT NULL DEFAULT 0,
    prerequisite_item_id UUID REFERENCES learning_path_items(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_learning_path_items_path_order ON learning_path_items (path_id, item_order);

CREATE TABLE IF NOT EXISTS learning_attempts (
    attempt_id UUID PRIMARY KEY,
    session_id UUID,
    user_id UUID NOT NULL,
    class_id UUID NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    context_type VARCHAR(32) NOT NULL,
    context_ref VARCHAR(96) NOT NULL,
    context_id UUID NOT NULL,
    lab_id UUID NOT NULL,
    version_id UUID,
    attempt_number INT NOT NULL,
    state VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    effective_deadline TIMESTAMPTZ,
    submitted_at TIMESTAMPTZ,
    graded_at TIMESTAMPTZ,
    raw_score NUMERIC(10, 2),
    max_score NUMERIC(10, 2),
    late_days INT NOT NULL DEFAULT 0,
    final_score NUMERIC(10, 2),
    steps_passed INT NOT NULL DEFAULT 0,
    steps_total INT NOT NULL DEFAULT 0,
    step_results JSONB NOT NULL DEFAULT '{}'::jsonb,
    last_step_checked_at TIMESTAMPTZ,
    auto_compensated_seconds INT NOT NULL DEFAULT 0,
    extra_time_minutes INT NOT NULL DEFAULT 0,
    lost_at TIMESTAMPTZ,
    cpu_alert_at TIMESTAMPTZ,
    cpu_ratio NUMERIC(6, 4),
    recording_available BOOLEAN NOT NULL DEFAULT FALSE,
    variant_values JSONB,
    CONSTRAINT uk_learning_attempts_number UNIQUE (context_type, context_id, user_id, attempt_number)
);

CREATE INDEX IF NOT EXISTS idx_attempts_active_deadline
    ON learning_attempts (context_type, state, effective_deadline)
    WHERE state IN ('ACTIVE', 'LOST');
CREATE INDEX IF NOT EXISTS idx_attempts_session ON learning_attempts (session_id);
CREATE INDEX IF NOT EXISTS idx_attempts_context_user ON learning_attempts (context_type, context_id, user_id);
