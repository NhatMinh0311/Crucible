# Đặc tả tính năng: Kỳ thi — lên lịch có đặt trước, phòng chờ, vào thi, nộp tự động, bù giờ, cộng giờ

| Thuộc tính | Giá trị |
|---|---|
| Nhánh | `feat/m3-lich-thi` |
| Ngày tạo | 09/12/2026 |
| Trạng thái | Đã duyệt |
| Issue | #45 |
| Tài liệu tham chiếu | `CR-DOC-01` (L04–L06, L16), `CR-DOC-03` mục 3.4 & 4.1, `CR-DOC-10` (UC05, UC14), `CR-DOC-11` (`SCR-11`, `SCR-13`, `SCR-26`), `CR-MOD-M3` (`BR-M3.07`–`BR-M3.10`, `BR-M3.12`, `BR-M3.13`, `BR-M3.16`–`BR-M3.18`, `BR-M3.25`), `contracts/runtime-api.yaml` 1.2.0, `contracts/content-api.yaml` 1.0.0, `contracts/events.asyncapi.yaml` 1.0.0 |

## 1. Mục tiêu

Hiện thực vòng đời đầy đủ của kỳ thi đồng loạt trong module M3 (`learning-service` và `web/src/modules/learning`):

1. Lên lịch, đổi giờ, hủy kỳ thi gắn đặt trước tài nguyên bên M1 (`createReservation`, `resizeReservation`, `cancelReservation`, `findCapacityWindows`, kèm `warmImages` và `warmCapabilities`).
2. Đồng bộ tự động số chỗ đặt trước khi sĩ số lớp tăng hoặc giảm (qua nhập CSV hoặc xóa sinh viên), ghi nhận `shortfall_slots` + gửi thông báo cảnh báo giảng viên và nút thử lại.
3. Chuyển pha vòng đời kỳ thi tự động (`SCHEDULED` → `WAITING_ROOM` → `IN_PROGRESS` → `ENDED`) và phát sự kiện `learning.exam.closed` qua outbox.
4. Phòng chờ thi (`SCR-13`): đếm ngược, hiển thị quy chế, kiểm tra kết nối bằng môi trường mẫu 5 phút (`context.ref = lobby:<examId>`).
5. Vào thi đồng loạt (`POST /v1/exams/{examId}/attempts`), chặn vào muộn sau `entry_deadline`, nộp bài sớm có xác nhận hai bước, tự động nộp khi hết giờ riêng của từng sinh viên.
6. Bù giờ tự động khi nhận sự kiện `runtime.session.lost` và `content.attempt.resumed` (trần `auto_compensation_max_minutes`); xử lý dừng bất thường `OUT_OF_MEMORY` / `ENVIRONMENT_FAILED` không bù giờ; cộng giờ thủ công của giảng viên và đề xuất cộng giờ của trợ giảng (trần `extra_time_max_minutes`, hết hiệu lực đề xuất `PENDING` khi nộp bài).

## 2. Kịch bản người dùng và tiêu chí chấp nhận

- **US1 — Lên lịch, đổi giờ và hủy kỳ thi (`AC-L2.1`, `AC-R2.7`, `BR-M3.07`, `UC14`, `SCR-26`):**
  - Giảng viên chọn bài lab đã xuất bản (cố định `versionId`), giờ bắt đầu/kết thúc (không vượt `exam.maxDurationMinutes`), hạn chót vào thi (`startTime <= entryDeadline <= endTime`), chế độ phản hồi (`FULL`, `RECORDED_ONLY`, `DISABLED`), gợi ý, thời hạn phúc khảo (`regradeWindowDays`).
  - Hệ thống chốt 4 tham số `exam.*` từ bảng `settings` vào dòng `exams`, gọi `createReservation` bên M1 với `slots = sĩ số SV`, `warmImages`, `warmCapabilities`.
  - Khi M1 trả `409 CAPACITY_UNAVAILABLE`, hệ thống không lưu kỳ thi, gọi `findCapacityWindows` (`07:00`–`21:00`, `limit = 3`) và trả lỗi `409 CAPACITY_UNAVAILABLE` kèm số chỗ cần/còn và tối đa 3 khung giờ gợi ý.
  - Khi đổi giờ kỳ thi (`PATCH /v1/exams/{examId}`), gọi `resizeReservation` với `startsAt`, `endsAt` mới; nếu M1 trả `409 CAPACITY_UNAVAILABLE` trả kèm khung giờ gợi ý và giữ nguyên giờ cũ; nếu M1 trả `409 RESERVATION_STARTED` giữ nguyên giờ cũ và chuyển tiếp mã lỗi.
  - Khi hủy kỳ thi trước `start_time` (`DELETE /v1/exams/{examId}`), gọi `cancelReservation` bên M1 (và phát `learning.exam.closed` nếu đang ở `WAITING_ROOM`), chuyển `CANCELLED`.
- **US2 — Đồng bộ số chỗ đặt trước theo sĩ số lớp (`AC-L2.13`, `BR-M3.18`):**
  - Khi nhập CSV hoặc xóa thành viên làm thay đổi sĩ số lớp có kỳ thi ở trạng thái `SCHEDULED`/`WAITING_ROOM`/`IN_PROGRESS` chưa qua `end_time`:
    - Sĩ số mới = 0: không gọi M1.
    - Tăng sĩ số: gọi `resizeReservation`; nếu M1 trả `409 CAPACITY_UNAVAILABLE` hoặc `402 RESERVATION_BUDGET_EXHAUSTED`, việc thêm SV vẫn thành công, giữ `reserved_slots`, ghi `shortfall_slots` + `shortfall_reason`, gửi thông báo + email `EXAM_RESERVATION_SHORTFALL` cho giảng viên và cho phép gọi `POST /v1/exams/{examId}/reservation-sync`.
    - Giảm sĩ số: gọi `resizeReservation`; nếu M1 trả `409 RESERVATION_SLOTS_IN_USE` hoặc `409 RESERVATION_CLOSED`, giữ `reserved_slots`, không cảnh báo và việc xóa SV vẫn thành công.
- **US3 — Phòng chờ, vào thi đồng loạt và nộp bài (`AC-L2.2`, `AC-L2.3`, `AC-L2.7`, `AC-L2.8`, `BR-M3.08`, `BR-M3.09`, `BR-M3.12`, `BR-M3.13`, `BR-M3.25`, `SCR-13`):**
  - Phòng chờ mở từ `start_time - waiting_room_minutes`; `POST /v1/exams/{examId}/connection-check` tạo lượt `PRACTICE` với `context.ref = lobby:<examId>`, `deadline = min(now + 5m, start_time)`.
  - Vào thi (`POST /v1/exams/{examId}/attempts`) gọi `createAttempt` với `context = {EXAM, exam:<id>}`, `versionId` cố định, `reservationRef = exam:<id>`, `deadline = end_time`, `sessionUntil = end_time + auto_compensation_max_minutes + extra_time_max_minutes`.
  - Vào thi lần đầu sau `entry_deadline` trả `409 EXAM_ENTRY_CLOSED`; đã nộp trả `409 EXAM_ALREADY_SUBMITTED`; đã tạo lượt trước `entry_deadline` vẫn được tiếp tục.
  - Nộp sớm (`POST /v1/exams/{examId}/submit`) hết hiệu lực các đề xuất cộng giờ `PENDING`, gọi `submitAttempt`, chặn vào lại; trên `SCR-13` yêu cầu xác nhận 2 lần.
  - Hết giờ riêng (`effective_deadline`), `AutoSubmitExamsTask` gọi `submitAttempt`; khi `now >= end_time` VÀ toàn bộ lượt đã nộp/chấm, kỳ thi chuyển `ENDED` và phát `learning.exam.closed`.
- **US4 — Bù giờ tự động, sự cố môi trường và cộng giờ thủ công (`AC-L2.4`, `AC-L2.11`, `AC-L2.12`, `BR-M3.10`, `BR-M3.16`, `BR-M3.17`):**
  - Nhận `runtime.session.lost` ghi `lost_at`; nhận `content.attempt.resumed` tính gián đoạn `event.time - lost_at`, bù không quá `auto_compensation_max_minutes * 60` giây vào `effective_deadline`, lưu bản ghi `exam_time_adjustments` (`AUTO_COMPENSATION`, `APPROVED`).
  - Nhận `runtime.session.terminated` với `OUT_OF_MEMORY` hoặc `ENVIRONMENT_FAILED` giữ quyền khôi phục cho lượt chưa nộp và không bù giờ.
  - Cộng giờ thủ công (`POST /v1/exams/{examId}/time-adjustments`) bắt buộc `reason`; giảng viên duyệt trực tiếp (vượt `extra_time_max_minutes` trả `409 EXTRA_TIME_LIMIT`), trợ giảng tạo đề xuất `PENDING` gửi `EXTRA_TIME_PROPOSED` cho giảng viên duyệt/từ chối qua `PATCH /v1/exam-time-adjustments/{adjustmentId}`. Đề xuất `PENDING` tự chuyển `EXPIRED` khi sinh viên nộp bài.

## 3. Trường hợp biên

1. Lớp chưa có sinh viên (`studentCount == 0`): từ chối lên lịch kỳ thi (`400 VALIDATION_FAILED`) vì `ReservationCreate.slots` bên M1 yêu cầu tối thiểu 1 chỗ.
2. Người ngoài lớp truy cập bất kỳ endpoint `/v1/classes/{classId}/exams`, `/v1/exams/{examId}*` đều nhận `404 NOT_FOUND` cùng thông điệp với tài nguyên không tồn tại (`CR-DOC-03` mục 3.2).
3. Sự kiện trùng hoặc cũ hơn `sequence` trên RabbitMQ bị loại qua `InboxGuard`.
4. `WAITING_ROOM_CHECK_LAB_ID` chưa được cấu hình trên môi trường: trả `503 SERVICE_UNAVAILABLE` với mã `WAITING_ROOM_CHECK_NOT_CONFIGURED` rõ ràng.

## 4. Điểm cần làm rõ

Toàn bộ quy tắc nghiệp vụ, mã lỗi, bảng dữ liệu và hợp đồng M1/M2 đã được chốt trong `CR-MOD-M3` (phiên bản 1.4), `contracts/runtime-api.yaml` (1.2.0), `contracts/content-api.yaml` (1.0.0) và `contracts/events.asyncapi.yaml` (1.0.0); không còn điểm mờ nghiệp vụ.
