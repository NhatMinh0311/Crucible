-- Lần phát hiện dùng CPU bất thường (BR-M1.25, spec 013, #22). action là cách xử lý cuối cùng: WARNED khi phiên luyện
-- tập được gỡ cảnh báo, TERMINATED khi phiên bị kết thúc RESOURCE_ABUSE, REPORTED với phiên thi.
CREATE TABLE resource_violations (
    id            uuid        PRIMARY KEY,
    session_id    uuid        NOT NULL REFERENCES sessions (id),
    owner_user_id uuid        NOT NULL,
    priority      text        NOT NULL,
    detected_at   timestamptz NOT NULL,
    cpu_ratio     numeric     NOT NULL,
    action        text        NOT NULL
);
CREATE INDEX resource_violations_detected ON resource_violations (detected_at DESC, id DESC);
CREATE INDEX resource_violations_owner ON resource_violations (owner_user_id, detected_at DESC, id DESC);
