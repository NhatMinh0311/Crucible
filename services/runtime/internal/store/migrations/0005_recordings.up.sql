-- Bản ghi phiên theo asciicast v2 (spec 009, #14). Mỗi phiên có tối đa một bản ghi; dòng được tạo ở sự kiện terminal
-- đầu tiên. parts tăng sau mỗi phần tải lên SeaweedFS thành công để runtime-api khởi động lại tiếp tục đúng số thứ tự.
CREATE TABLE recordings (
    session_id       uuid PRIMARY KEY REFERENCES sessions (id),
    started_at       timestamptz NOT NULL,
    parts            integer     NOT NULL DEFAULT 0,
    finished_at      timestamptz,
    duration_seconds integer,
    size_bytes       bigint,
    deleted_at       timestamptz
);
CREATE INDEX recordings_unfinished ON recordings (session_id) WHERE finished_at IS NULL;
CREATE INDEX recordings_retained ON recordings (finished_at) WHERE finished_at IS NOT NULL AND deleted_at IS NULL;
