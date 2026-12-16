# Đặc tả: Ghi phiên terminal và dòng lệnh đã nhập

| Thuộc tính | Giá trị |
|---|---|
| Mã | 009-runtime-ghi-phien |
| Module | M1 `runtime-api` |
| Mốc | MB (#14) |
| Trạng thái | Đã duyệt (16/12/2026) |
| Ngày lập | 16/12/2026 |
| Issue | #14 |
| Tài liệu liên quan | CR-DOC-01 R10, AC-R3.4; CR-DOC-02 mục 5 (luồng kết thúc phiên); CR-DOC-03 mục 3.2, 5, 6; CR-DOC-04 mục 8; CR-DOC-05 T8, T11; CR-MOD-M1 mục 6, 8, 12; CR-MOD-M3 L08, L09, BR-M3.11; ADR-0006, ADR-0014; thử nghiệm S3 |
| Yêu cầu ban đầu | #14 "Ghi phiên asciicast lên SeaweedFS, runtime.recording.available, tái dựng dòng lệnh" |

## 1. Mục tiêu

Mọi phiên được ghi lại luồng terminal để giảng viên, trợ giảng xem lại (L08) và để xử lý gian lận (L09, L13). Bản ghi
phát lại được đúng trình tự và nhịp thời gian (AC-R3.4). Với phiên thi, M1 tái dựng từng dòng lệnh học viên đã nhập và
phát sự kiện `runtime.terminal.input-line` để M3 phân tích (R10).

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Ghi đầu ra (và đầu vào khi `recordInput`) của kết nối tương tác theo asciicast v2, tải từng đoạn lên SeaweedFS | Trình phát bản ghi trên giao diện (M3, SCR-14, SCR-28) |
| Ghép bản ghi khi phiên kết thúc, phát `runtime.recording.available` | Phân tích gian lận từ dòng lệnh (M3, L09) |
| `getRecording` trả đường dẫn tải có chữ ký, hết hạn sau 5 phút; `runtime-api` phục vụ đường dẫn đó | Mở SeaweedFS ra ngoài `cr-server` |
| Tái dựng dòng lệnh và phát `runtime.terminal.input-line` cho phiên có `recordInput` | Ghi kết nối xem trực tiếp (người xem không gửi dữ liệu) |
| Xóa bản ghi quá thời hạn giữ (FR-010) | Sao lưu bản ghi ra máy vật lý (#17) |

## 3. Câu chuyện người dùng

### US1 — Giảng viên xem lại phiên của học viên (ưu tiên P1)

Giảng viên mở bản ghi phiên của một học viên trong lớp và xem lại đúng những gì đã hiện trên terminal, đúng nhịp thời
gian.

**Kiểm chứng độc lập:** dựng phiên, gõ lệnh qua terminal, kết thúc phiên; tải bản ghi bằng đường dẫn của `getRecording`;
bản ghi là asciicast v2 hợp lệ, có đủ đầu ra theo thứ tự.

1. **Cho** phiên đã kết thúc có đầu ra terminal, **khi** M3 gọi `getRecording`, **thì** nhận `url`, `expiresAt` (5
   phút), `durationSeconds`; tải `url` không cần token được tệp asciicast v2.
2. **Cho** đường dẫn đã quá `expiresAt` hoặc bị sửa, **khi** tải, **thì** nhận 403 hoặc 404, không lộ nội dung.
3. **Cho** học viên mất kết nối rồi kết nối lại, **khi** xem bản ghi, **thì** đầu ra của các lần kết nối nằm trên một
   dòng thời gian, khoảng mất kết nối giữ nguyên độ dài.
4. **Cho** phiên chưa có đầu ra terminal nào (học viên không mở terminal), **khi** gọi `getRecording`, **thì** nhận 404.

### US2 — M3 biết khi bản ghi sẵn sàng (ưu tiên P1)

1. **Cho** phiên kết thúc với bất kỳ lý do nào, **khi** bản ghi đã ghép xong, **thì** M1 phát
   `runtime.recording.available` với `durationSeconds` và `labels` của phiên.
2. **Cho** phiên đang chạy, **khi** gọi `getRecording`, **thì** nhận 404 (bản ghi chỉ có sau khi phiên kết thúc).

### US3 — M3 nhận dòng lệnh đã nhập của phiên thi (ưu tiên P2)

1. **Cho** phiên `recordInput = true`, **khi** học viên gõ một dòng và nhấn Enter, **thì** M1 phát
   `runtime.terminal.input-line` với dòng đã tái dựng, thời điểm nhập, `pasted`.
2. **Cho** học viên dán một khối lệnh dài hơn 200 byte trong một khung, **khi** tái dựng, **thì** các dòng thuộc khối đó
   có `pasted = true`.
3. **Cho** học viên gõ nhanh, **khi** quá 5 dòng mỗi giây, **thì** M1 phát tối đa 5 sự kiện mỗi giây mỗi phiên, dòng
   vượt bị bỏ và ghi log; bản ghi vẫn đầy đủ.
4. **Cho** phiên `recordInput = false`, **khi** gõ lệnh, **thì** không có sự kiện `input-line` và bản ghi không có sự kiện
   đầu vào.

## 4. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | Mọi phiên có kết nối tương tác được ghi; người xem không được ghi |
| FR-002 | Bản ghi theo asciicast v2: header `version`, `width`, `height`, `timestamp`; sự kiện `"o"` đầu ra, `"i"` đầu vào (chỉ khi `recordInput`), `"r"` đổi kích thước; thời gian tính từ lần kết nối tương tác đầu tiên của phiên |
| FR-003 | Đệm theo phiên; phần được tải lên SeaweedFS thành `recordings/<sessionId>/<số thứ tự 6 chữ số>.part` ngay khi đệm đạt 64 KB hoặc sau 10 giây kể từ sự kiện đầu của đệm. Kho khỏe mà đệm quá nửa trần thì vòng đọc đầu ra chờ lượt tải (tối đa 2 giây) thay vì bỏ đầu ra: phiên in tràn chậm lại theo tốc độ tải; một lần chờ hết hạn mà đệm không giảm (kho treo) thì thôi ghìm tới khi tải thành công. Kho có phần tải thành công thì phiên đang chờ thử lại được tải ngay. Mỗi phiên ghi tối đa 256 MiB đầu ra; vượt thì ghi một dòng báo, ngừng ghi đầu ra nhưng vẫn ghi đầu vào và đổi kích thước. Lỗi tải được thử lại với khoảng chờ tăng dần (2 tới 30 giây); đệm giữ tối đa 1 MB mỗi phiên và 64 MB tổng mọi phiên của một `runtime-api` (tính cả chi phí cố định mỗi sự kiện), vượt thì bỏ phần cũ nhất (của phiên đang giữ nhiều nhất khi vượt trần tổng) và ghi log |
| FR-004 | Khi phiên kết thúc (mọi lý do), đẩy phần còn đệm, ghép các phần thành `recordings/<sessionId>.cast`, xóa các phần, ghi `durationSeconds`, phát `runtime.recording.available` trong cùng transaction với dòng ghi nhận bản ghi |
| FR-005 | `runtime-api` dừng có kiểm soát: đẩy phần còn đệm trước khi thoát (CR-DOC-04 mục 6). Khi khởi động và mỗi 5 phút, phiên đã kết thúc còn phần chưa ghép được ghép tiếp (lần ghép trước lỗi hoặc `runtime-api` dừng giữa chừng). Mỗi phiên chỉ một lượt ghép tại một thời điểm; đầu ra đến sau khi bắt đầu ghép bị bỏ |
| FR-006 | `getRecording`: scope `runtime.recordings.read`; phiên chưa kết thúc hoặc chưa có bản ghi trả 404; trả `url` tới `runtime-api` kèm chữ ký HMAC-SHA256 của (mã phiên, thời điểm hết hạn), hết hạn sau 5 phút |
| FR-007 | Đường dẫn tải: không cần token; kiểm tra chữ ký bằng so sánh thời gian hằng, hết hạn hoặc sai chữ ký trả 403; trả `application/x-asciicast`, đọc trực tiếp từ SeaweedFS, không nạp cả tệp vào bộ nhớ |
| FR-008 | Tái dựng dòng lệnh theo kết nối (CR-MOD-M1 mục 6): ký tự in được thêm vào, `0x7f`/`0x08` xóa ký tự cuối, `Ctrl-U` xóa dòng, `\r` hoặc `\n` phát dòng (dòng rỗng không phát); chuỗi escape bị bỏ; dòng cắt ở 1024 ký tự; dòng thuộc khung nhập dài hơn 200 byte có `pasted` |
| FR-009 | `runtime.terminal.input-line` chỉ phát cho phiên `recordInput`; tối đa 5 sự kiện mỗi giây mỗi phiên |
| FR-010 | Bản ghi quá thời hạn giữ bị xóa khỏi SeaweedFS bởi tác vụ định kỳ (mỗi giờ); `getRecording` sau đó trả 404. Thời hạn tính từ lúc phiên kết thúc, theo tham số hệ thống (CR-DOC-01 mục 5.6): `recording.examRetentionDays` cho phiên `EXAM` (mặc định 60 ngày, 7–365), `recording.retentionDays` cho phiên khác (mặc định 15 ngày, 1–180); đổi tham số áp dụng cho cả bản ghi đã có |
| FR-011 | Khóa ký đường dẫn đọc từ biến môi trường `RECORDING_URL_KEY` (bí mật, ít nhất 32 byte); thiếu thì dịch vụ không khởi động khi bật ghi phiên |

## 5. Tiêu chí thành công

| Mã | Tiêu chí | Cách kiểm chứng |
|---|---|---|
| SC-001 | Bản ghi phát lại đúng thứ tự, nhịp thời gian (AC-R3.4) | Kiểm thử e2e: gõ lệnh có khoảng nghỉ đã biết, bản ghi có các sự kiện đúng thứ tự, chênh lệch thời gian khớp trong 100 ms |
| SC-002 | Không mất đầu ra khi tải lên lỗi tạm thời | Kiểm thử với SeaweedFS dừng rồi chạy lại trong phiên |
| SC-003 | Đường dẫn hết hạn, sửa chữ ký, sửa mã phiên đều bị từ chối | Kiểm thử API |
| SC-004 | Tái dựng dòng lệnh đúng với gõ phím, xóa, Ctrl-U, dán khối, chuỗi escape | Kiểm thử đơn vị theo bảng ca |
| SC-005 | Ghi phiên không làm tăng độ trễ terminal quá 1 ms p95 | Đo như S3 với ghi phiên bật |

## 6. Trường hợp biên

| Trường hợp | Xử lý |
|---|---|
| SeaweedFS không chạy khi phiên đang ghi | Đệm giữ tới 1 MB mỗi phiên, 64 MB tổng; thử lại; vượt thì bỏ phần cũ nhất, ghi log (FR-003). `runtime-api` không bị giết vì đệm bản ghi |
| `runtime-api` bị giết (không dừng có kiểm soát) | Mất tối đa 10 giây hoặc 64 KB cuối của mỗi phiên; phần đã tải được ghép khi khởi động lại (FR-005) |
| Hai kết nối tương tác liên tiếp (kết nối mới thay kết nối cũ, BR-M1.14) | Cùng một bản ghi; sự kiện `"r"` ghi kích thước của kết nối mới |
| Phiên chưa mở terminal | Không có bản ghi; không phát `recording.available`; `getRecording` trả 404 |
| Đầu ra có byte không phải UTF-8 | Thay bằng U+FFFD khi ghi chuỗi JSON (asciicast yêu cầu chuỗi UTF-8) |
| Bản ghi rất dài (phiên 8 giờ) | Ghép bằng luồng, không nạp vào bộ nhớ |

## 7. Giả định và phụ thuộc

- SeaweedFS đã có trong `deploy/compose.yaml` và `dev/compose.yaml`; cấu hình S3 (`S3_ENDPOINT`, `S3_BUCKET`,
  `S3_ACCESS_KEY`, `S3_SECRET_KEY`) được đưa vào `runtime-api`; bucket `recordings` do `runtime-api` tạo nếu chưa có.
- Đường dẫn tải là đường dẫn công khai của `runtime-api` qua Caddy (`https://<miền>/api/runtime/...`), cấu hình bằng
  `PUBLIC_BASE_URL`.
- Thêm đường dẫn tải và hai khóa tham số vào hợp đồng `runtime-api` là thay đổi tương thích (operation mới, giá trị mới
  của `SettingKey`, `getRecording` giữ nguyên lược đồ), đi pull request riêng trước mã (AGENTS.md mục 2).
- Thư viện S3: `minio-go` (giấy phép Apache 2.0, ít phụ thuộc).

## 8. Điểm cần làm rõ

### Phiên 16/12/2026

- Hỏi: `getRecording` trả đường dẫn ký sẵn nhưng SeaweedFS chỉ nằm trong mạng nội bộ; đường dẫn trỏ vào đâu? → Trả lời:
  `runtime-api` phục vụ, chữ ký HMAC hết hạn 5 phút; SeaweedFS không mở ra ngoài.
- Hỏi: ghi những phiên nào? → Trả lời: mọi phiên; dòng lệnh chỉ phát cho phiên thi (`recordInput`).
- Hỏi (sau review PR #81): đệm 4 MB mỗi phiên không giới hạn tổng; 60 phiên vượt bộ nhớ 256 MiB của `runtime-api`. Giới
  hạn thế nào? → Trả lời: 1 MB mỗi phiên, trần 64 MB tổng; vượt trần tổng thì bỏ phần cũ nhất của phiên giữ nhiều nhất.
- Quyết định (trưởng nhóm giao tự quyết các issue MB): trần 256 MiB đầu ra mỗi bản ghi; vượt thì vẫn ghi phím gõ để in tràn
  không tắt được việc ghi của phiên thi.
- Hỏi: giữ bản ghi trên SeaweedFS bao lâu? → Trả lời: phiên thi 60 ngày, phiên luyện tập 15 ngày; chỉnh được lúc chạy
  (tham số hệ thống `recording.examRetentionDays`, `recording.retentionDays`).
