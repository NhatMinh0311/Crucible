# Kế hoạch: Ghi phiên terminal và dòng lệnh đã nhập

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `spec.md` (009-runtime-ghi-phien, đã duyệt 16/12/2026) |
| Module | M1 `runtime-api` |
| Ngày lập | 16/12/2026 |

## 1. Thành phần

| Thành phần | Vị trí | Trách nhiệm |
|---|---|---|
| Bộ ghi | `internal/recording` (gói mới) | Đệm asciicast theo phiên, tải từng phần, ghép khi phiên kết thúc, xóa theo thời hạn, ký và kiểm tra đường dẫn tải |
| Kho đối tượng | `internal/recording/objects.go` | Giao diện `Objects` (`Put`, `Get`, `List`, `Delete`); hiện thực bằng `minio-go` với SeaweedFS; bản trong bộ nhớ cho kiểm thử |
| Tái dựng dòng lệnh | `internal/recording/lines.go` | Bộ đệm dòng theo kết nối (FR-008), giới hạn 5 sự kiện mỗi giây mỗi phiên (FR-009) |
| Terminal | `internal/terminal` | Gọi bộ ghi khi có đầu ra, đầu vào, đổi kích thước; gọi bộ tái dựng với phiên `recordInput`; kết thúc bản ghi khi `CloseSession` |
| API | `internal/httpapi` | `getRecording`; đường dẫn tải `GET /v1/recordings/{sessionId}` đứng ngoài xác thực bằng token (như `/v1/terminal`) |
| Cấu hình | `internal/config`, `cmd/runtime-api` | `S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `RECORDING_URL_KEY`, `PUBLIC_BASE_URL`; `S3_ENDPOINT` rỗng thì tắt ghi phiên (máy phát triển không chạy SeaweedFS) |
| Tham số hệ thống | `internal/settings` | `recording.examRetentionDays`, `recording.retentionDays` |

## 2. Dữ liệu

Migration `0005_recordings`:

```sql
CREATE TABLE recordings (
    session_id       uuid PRIMARY KEY REFERENCES sessions(id),
    started_at       timestamptz NOT NULL,   -- mốc thời gian 0 của bản ghi
    parts            integer     NOT NULL DEFAULT 0,
    finished_at      timestamptz,            -- đã ghép thành recordings/<id>.cast
    duration_seconds integer,
    size_bytes       bigint,
    deleted_at       timestamptz             -- đã xóa theo thời hạn giữ
);
CREATE INDEX recordings_unfinished ON recordings (session_id) WHERE finished_at IS NULL;
```

Dòng được tạo khi có sự kiện đầu tiên của phiên; `parts` tăng sau mỗi lần tải phần thành công, nên `runtime-api` khởi
động lại tiếp tục đúng số thứ tự và mốc thời gian. Phần đầu chứa dòng header asciicast.

## 3. Luồng

1. Đầu ra của shell (`broadcast`) → `Recorder.Output(id, p)`: thêm sự kiện `[t, "o", s]`. Byte UTF-8 chưa trọn ở cuối khối
   được giữ lại cho khối sau; byte sai được thay bằng U+FFFD.
2. Bộ ghi kiểm tra mỗi giây: đệm ≥ 64 KB hoặc sự kiện cũ nhất ≥ 10 giây → tải phần `recordings/<id>/<seq>.part`, tăng
   `parts` trong CSDL. Lỗi tải: giữ đệm, thử lại lần sau; đệm vượt 1 MB mỗi phiên hoặc 64 MB tổng thì bỏ phần cũ nhất.
3. `CloseSession` (phiên kết thúc) → `Recorder.Finish(id)` chạy nền: đẩy đệm, đọc lần lượt các phần ghi vào
   `recordings/<id>.cast` bằng luồng (`io.Pipe`), cập nhật `finished_at`, `duration_seconds`, `size_bytes` và ghi
   `runtime.recording.available` vào outbox trong một transaction, xóa các phần.
4. Khởi động: bản ghi chưa ghép của phiên đã kết thúc được ghép (FR-005). Dừng có kiểm soát: `Recorder.Flush` trước khi
   thoát.
5. Mỗi giờ: bản ghi đã ghép quá thời hạn giữ (theo `priority` và `ended_at` của phiên) bị xóa đối tượng, ghi `deleted_at`.

## 4. Đường dẫn tải

`url = PUBLIC_BASE_URL + "/v1/recordings/" + id + "?expires=" + unix + "&sig=" + hex(HMAC-SHA256(key, id + "." + unix))`.
Kiểm tra bằng `hmac.Equal`; hết hạn hoặc sai trả 403 `FORBIDDEN`; bản ghi đã xóa trả 404. Đường dẫn công khai của
`runtime-api` trên môi trường chuẩn là `https://<miền>/api/runtime`.

## 5. Ảnh hưởng tới hợp đồng (pull request riêng, trước mã)

- `runtime-api.yaml`: operation `downloadRecording` (`GET /v1/recordings/{sessionId}`, tham số `expires`, `sig`, không
  token, trả `application/x-asciicast`); mô tả `getRecording` nói rõ đường dẫn trỏ tới operation này; `SettingKey` thêm
  `recording.examRetentionDays`, `recording.retentionDays`. Phiên bản 1.3.0 (thêm operation).
- CR-DOC-01 mục 5.6: hai dòng tham số. CR-DOC-03: lịch sử thay đổi.

## 6. Kiểm thử

| Mã | Kiểm thử |
|---|---|
| SC-001, AC-R3.4 | e2e với Docker và kho đối tượng trong bộ nhớ: gõ lệnh có khoảng nghỉ, bản ghi đúng thứ tự, nhịp thời gian |
| SC-002 | Đơn vị: kho đối tượng trả lỗi rồi hồi phục, không mất sự kiện; vượt 1 MB mỗi phiên, 64 MB tổng thì bỏ phần cũ |
| SC-003 | API: đường dẫn hết hạn, sửa chữ ký, sửa mã phiên → 403; bản ghi đã xóa → 404 |
| SC-004 | Đơn vị: bảng ca tái dựng dòng lệnh; giới hạn 5 sự kiện mỗi giây |
| SC-005 | Đo như S3 trên `cr-lab` với ghi phiên bật |
| FR-005 | Đơn vị: khởi động lại giữa chừng tiếp tục số thứ tự; ghép bản ghi chưa ghép |
| FR-010 | Đơn vị: xóa theo thời hạn của phiên thi và phiên khác, theo tham số |
| Tích hợp SeaweedFS | Testcontainers `chrislusf/seaweedfs` chạy `Objects` thật (tải, đọc, liệt kê, xóa) |
