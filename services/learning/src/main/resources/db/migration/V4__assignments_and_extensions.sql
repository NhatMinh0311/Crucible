-- Migration V4: Tạo bảng assignments, assignment_extensions và shedlock (L03, AC-L1.2..AC-L1.4, AC-L1.6, BR-M3.02..BR-M3.04, BR-M3.06)

CREATE TABLE IF NOT EXISTS assignments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id UUID NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    lab_id UUID NOT NULL,
    version_id UUID,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    due_at TIMESTAMPTZ NOT NULL,
    max_attempts INT NOT NULL DEFAULT 1 CHECK (max_attempts >= 1),
    late_policy VARCHAR(32) NOT NULL DEFAULT 'REJECT',
    late_penalty_per_day NUMERIC(5, 4) NOT NULL DEFAULT 0 CHECK (late_penalty_per_day >= 0 AND late_penalty_per_day <= 1),
    max_late_days INT NOT NULL DEFAULT 0 CHECK (max_late_days >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_assignments_class_due ON assignments (class_id, due_at);
CREATE INDEX IF NOT EXISTS idx_assignments_due_at ON assignments (due_at);

CREATE TABLE IF NOT EXISTS assignment_extensions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    assignment_id UUID NOT NULL REFERENCES assignments(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    extended_due_at TIMESTAMPTZ NOT NULL,
    reason TEXT NOT NULL,
    granted_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_assignment_extensions_user UNIQUE (assignment_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_assignment_extensions_assignment ON assignment_extensions (assignment_id);

CREATE TABLE IF NOT EXISTS shedlock (
    name VARCHAR(64) PRIMARY KEY,
    lock_until TIMESTAMPTZ NOT NULL,
    locked_at TIMESTAMPTZ NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);

ALTER TABLE learning_attempts
    ADD COLUMN IF NOT EXISTS idempotency_key UUID;

CREATE UNIQUE INDEX IF NOT EXISTS uk_learning_attempts_user_idempotency
    ON learning_attempts (user_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
