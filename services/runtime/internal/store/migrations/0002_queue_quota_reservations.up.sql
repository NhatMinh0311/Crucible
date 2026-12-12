-- Hàng đợi, hạn mức giờ máy, đặt trước tài nguyên, nhận sự kiện (specs/006-runtime-hang-doi-han-muc, CR-MOD-M1 mục 7).

-- capacity_bytes: chi phí bộ nhớ chốt lúc cấp phiên; reserved_slot: phiên được cấp vào chỗ đặt trước (BR-M1.6).
ALTER TABLE sessions
    ADD COLUMN admitted_at    timestamptz,
    ADD COLUMN capacity_bytes bigint  NOT NULL DEFAULT 0,
    ADD COLUMN reserved_slot  boolean NOT NULL DEFAULT false;

CREATE INDEX sessions_pending ON sessions (created_at) WHERE phase = 'PENDING';
CREATE INDEX sessions_active_quota ON sessions (quota_account_ref)
    WHERE phase IN ('PENDING', 'PROVISIONING', 'READY', 'EXPIRING');

-- Tài khoản hạn mức hai cấp: trần của giảng viên (không có cha), hạn mức của lớp (BR-M1.18).
CREATE TABLE quota_accounts (
    ref                            text PRIMARY KEY,
    parent_ref                     text REFERENCES quota_accounts (ref),
    weekly_minutes                 int         NOT NULL,
    max_concurrent_sessions        int         NOT NULL,
    monthly_reservation_slot_hours int,
    created_at                     timestamptz NOT NULL DEFAULT now(),
    updated_at                     timestamptz NOT NULL DEFAULT now(),
    CHECK (parent_ref IS NULL OR monthly_reservation_slot_hours IS NULL),
    CHECK (parent_ref IS DISTINCT FROM ref)
);
CREATE INDEX quota_accounts_parent ON quota_accounts (parent_ref) WHERE parent_ref IS NOT NULL;

-- Sổ giờ máy: một dòng cho mỗi phiên khi kết thúc (BR-M1.3).
CREATE TABLE usage_ledger (
    id                bigserial PRIMARY KEY,
    quota_account_ref text        NOT NULL REFERENCES quota_accounts (ref),
    session_id        uuid        NOT NULL UNIQUE REFERENCES sessions (id),
    week_start        date        NOT NULL,
    minutes           int         NOT NULL,
    priority          text        NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX usage_ledger_week ON usage_ledger (quota_account_ref, week_start);

-- Đặt trước tài nguyên cho kỳ thi (BR-M1.6, BR-M1.7, BR-M1.20). slot_cost_bytes, root_ref chốt lúc tạo.
CREATE TABLE reservations (
    id                uuid PRIMARY KEY,
    reservation_ref   text        NOT NULL,
    quota_account_ref text        NOT NULL REFERENCES quota_accounts (ref),
    root_ref          text        NOT NULL REFERENCES quota_accounts (ref),
    profile           text        NOT NULL,
    slots             int         NOT NULL CHECK (slots > 0),
    slot_cost_bytes   bigint      NOT NULL,
    starts_at         timestamptz NOT NULL,
    ends_at           timestamptz NOT NULL,
    slot_hours        numeric     NOT NULL,
    budget_month      date        NOT NULL,
    prepull_images    text[]      NOT NULL,
    capabilities      text[]      NOT NULL DEFAULT '{}',
    cancelled_at      timestamptz,
    closed_at         timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    CHECK (starts_at < ends_at)
);
CREATE UNIQUE INDEX reservations_ref_open ON reservations (reservation_ref) WHERE cancelled_at IS NULL;
CREATE INDEX reservations_window ON reservations (starts_at, ends_at) WHERE cancelled_at IS NULL;
CREATE INDEX reservations_budget ON reservations (root_ref, budget_month);

-- Nhận sự kiện: loại trùng và thứ tự theo subject (CR-DOC-03 mục 5.2), cùng cấu trúc với thư viện của M2, M3.
CREATE TABLE crucible_inbox (
    event_id      uuid        PRIMARY KEY,
    processed_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE crucible_inbox_sequence (
    subject        text   PRIMARY KEY,
    last_sequence  bigint NOT NULL
);
