# Đặc tả tính năng: Giám sát kỳ thi, xem trực tiếp terminal và xem lại bản ghi

| Thuộc tính | Giá trị |
|---|---|
| Nhánh | `feat/m3-giam-sat` |
| Ngày tạo | 27/12/2026 |
| Trạng thái | Đã duyệt |
| Issue | #47 |
| Tài liệu tham chiếu | `CR-DOC-01` (`L07`, `L08`, `AC-L2.5`, `AC-L2.6`, `AC-L2.9`, `AC-L2.10`), `CR-DOC-10` (`UC15`), `CR-DOC-11` (`SCR-27`, `SCR-28`), `CR-MOD-M3` (`BR-M3.11`, `BR-M3.14`, `BR-M3.15`), `contracts/runtime-api.yaml` (`createViewTicket`, `getRecording`), `contracts/events.asyncapi.yaml` (`runtime.session.resource-alert`, `runtime.recording.available`, `content.attempt.step-checked`) |

## 1. Mục tiêu

Hiện thực đầy đủ chức năng giám sát kỳ thi thời gian thực (`SCR-27`), xem trực tiếp terminal chỉ đọc (`SCR-28`) và xem lại bản ghi asciicast có phân quyền nghiêm ngặt theo vai trò trong module M3 (`learning-service` và `web/src/modules/learning`):

1. **Lắng nghe sự kiện giám sát từ M1:** bổ sung binding `runtime.session.resource-alert` (`BR-M3.15`, `AC-L2.10` — cập nhật `cpu_alert_at`, `cpu_ratio` cho phiên `EXAM`/`REPORTED`, không tạo `cheating_signals` và không ảnh hưởng điểm) và `runtime.recording.available` (`L08` — đánh dấu `recording_available = true`) trong `RuntimeEventsListener` & `RuntimeEventHandlerService`.
2. **API giám sát kỳ thi (`GET /v1/exams/{examId}/monitor`):** trả về thông tin kỳ thi, tổng quan trạng thái thí sinh, bảng từng sinh viên trong lớp (MSSV, họ tên, trạng thái `NOT_STARTED`/`ACTIVE`/`LOST`/`SUBMITTED`/`GRADED`, tiến độ chấm ngầm `stepsPassed`/`stepsTotal`/`rawScore`/`lastStepCheckedAt`, bù giờ tự động, cộng giờ thủ công, cảnh báo CPU `cpuAlertAt`/`cpuRatio`, cờ `recordingAvailable`, số tín hiệu gian lận) và danh sách đề xuất cộng giờ `PENDING` của trợ giảng.
3. **API cấp vé xem trực tiếp (`POST /v1/exams/{examId}/participants/{userId}/view-ticket`):** chỉ giảng viên phụ trách, trợ giảng của lớp hoặc `ADMIN` gọi được (`BR-M3.11`, `AC-L2.5`); kiểm tra quyền lớp trước khi gọi `TerminalApi.createViewTicket` bên M1 với `viewerUserId` của người xem; tuyệt đối không ghi vé vào log.
4. **API xem lại bản ghi phiên (`GET /v1/attempts/{attemptId}/recording`):** phân quyền theo `BR-M3.11`, `AC-L2.5`, `AC-L2.9`:
   - Người ngoài lớp (trừ `ADMIN`): trả `404 NOT_FOUND` cùng thông điệp với lượt không tồn tại.
   - Giảng viên, trợ giảng của lớp, `ADMIN`: được xem bản ghi mọi lượt trong lớp.
   - Sinh viên: chỉ xem được bản ghi của chính mình (xem của sinh viên khác trả `403 FORBIDDEN`); riêng lượt thi (`EXAM`), nếu kỳ thi chưa ở trạng thái `PUBLISHED` trả `403 FORBIDDEN`.
5. **Giao diện `SCR-27` và `SCR-28`:**
   - Màn hình `ExamMonitorPage` (`SCR-27`, route `/exams/:examId/monitor`): tự động làm mới định kỳ (10 giây), hiển thị bảng thí sinh với biểu tượng cảnh báo CPU, tiến độ chấm ngầm gần nhất, bù giờ/cộng giờ, thanh duyệt đề xuất cộng giờ của trợ giảng, hộp thoại cộng giờ / đề xuất cộng giờ, nút mở xem trực tiếp (`SCR-28`) cho phiên đang hoạt động và nút xem lại bản ghi (`SCR-28`) cho phiên đã có bản ghi.
   - Hộp xem trực tiếp / phát lại bản ghi (`SCR-28`, `ExamSessionViewerModal`): chế độ xem trực tiếp kết nối WebSocket chỉ đọc bằng `@xterm/xterm` theo vé `VIEW` (không gửi dữ liệu bàn phím lên phiên); chế độ xem lại phát asciicast bằng `asciinema-player` qua URL có chữ ký từ `/v1/attempts/{attemptId}/recording`.
   - Gắn nút **Giám sát (`SCR-27`)** vào từng kỳ thi trong `ExamsTab` cho giảng viên và trợ giảng.

## 2. Tiêu chí chấp nhận

- `AC-L2.5` (`BR-M3.11`): Giảng viên/trợ giảng lấy được vé xem trực tiếp (`createViewTicket`) và xem được bản ghi phiên (`getRecording`); sinh viên gọi `view-ticket` hoặc `monitor` nhận `403 FORBIDDEN`; người ngoài lớp nhận `404 NOT_FOUND`.
- `AC-L2.6` (`BR-M3.14`): Tiến độ thí sinh trên `SCR-27` phản ánh `steps_passed`, `raw_score`, `last_step_checked_at` từ `content.attempt.step-checked` (gồm `trigger = PERIODIC`) bất kể `feedback_mode`.
- `AC-L2.9` (`BR-M3.11`): Trước khi kỳ thi ở trạng thái `PUBLISHED`, sinh viên gọi `GET /v1/attempts/{attemptId}/recording` nhận `403 FORBIDDEN`; sau khi `PUBLISHED`, sinh viên xem được bản ghi của chính mình và vẫn bị `403` khi xem của bạn khác.
- `AC-L2.10` (`BR-M3.15`): Nhận `runtime.session.resource-alert` (`priority = EXAM`, `action = REPORTED`) ghi `cpu_alert_at`, `cpu_ratio` vào `learning_attempts` và hiển thị biểu tượng cảnh báo trên `SCR-27` trong vòng ≤ 30 giây (polling 10 giây); không ảnh hưởng điểm.

## 3. Trường hợp biên

1. Thí sinh chưa bắt đầu làm bài (`NOT_STARTED`) hoặc phiên đã kết thúc (`SUBMITTED`/`GRADED`) khi giám thị bấm xem trực tiếp: trả `409 SESSION_NOT_ACTIVE`.
2. Bản ghi chưa sẵn sàng hoặc đã quá hạn giữ bên M1 (M1 trả `404`): M3 trả `404 NOT_FOUND`, giao diện hiển thị thông báo phù hợp kèm nút thử lại.
3. Sự kiện `runtime.session.resource-alert` có `priority = PRACTICE` hoặc `action != REPORTED`: bỏ qua, không ghi `cpu_alert_at`.

## 4. Điểm cần làm rõ

Toàn bộ quy tắc phân quyền, mã lỗi, hợp đồng M1 (`createViewTicket`, `getRecording`) và sự kiện AsyncAPI đã chốt trong `CR-MOD-M3` và `contracts/`; không còn điểm mờ nghiệp vụ.
