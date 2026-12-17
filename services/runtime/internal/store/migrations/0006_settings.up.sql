-- Tham số hệ thống của M1 (BR-M1.27, spec 012, #20). settings chỉ có dòng của tham số đã được sửa; tham số chưa sửa dùng
-- mặc định trong mã (internal/settings). Mỗi lần sửa ghi settings_history trong cùng transaction.
CREATE TABLE settings (
    key        text        PRIMARY KEY,
    value      numeric     NOT NULL,
    updated_at timestamptz NOT NULL,
    updated_by uuid        NOT NULL
);
CREATE TABLE settings_history (
    id         bigserial   PRIMARY KEY,
    key        text        NOT NULL REFERENCES settings (key),
    old_value  numeric     NOT NULL,
    new_value  numeric     NOT NULL,
    changed_at timestamptz NOT NULL,
    changed_by uuid        NOT NULL
);
CREATE INDEX settings_history_key ON settings_history (key, changed_at DESC, id DESC);
