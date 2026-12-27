# Kế hoạch kỹ thuật: Giám sát kỳ thi, xem trực tiếp terminal và xem lại bản ghi

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/023-m3-giam-sat/spec.md` |
| Issue | #47 |
| Phạm vi | `services/learning/`, `web/src/modules/learning/`, `web/src/locales/{vi,en}/learning.json`, `docs/08-nhat-ky-su-dung-ai.md` |

## 1. Dữ liệu

Các cột `cpu_alert_at`, `cpu_ratio`, `recording_available`, `steps_passed`, `steps_total`, `raw_score`, `last_step_checked_at` đã có sẵn trong bảng `learning_attempts` (từ `V3`); không cần thêm migration mới.

## 2. Hợp đồng OpenAPI nội bộ (`services/learning/api/openapi.yaml`)

Mở rộng tag `exams` (phiên bản `0.7.0`):
- `GET /v1/exams/{examId}/monitor` (`getExamMonitor`) → `ExamMonitorResponse`
- `POST /v1/exams/{examId}/participants/{userId}/view-ticket` (`createExamParticipantViewTicket`) → `ExamViewTicketResponse`
- `GET /v1/attempts/{attemptId}/recording` (`getAttemptRecording`) → `AttemptRecordingResponse`

## 3. Backend (`services/learning`)

- `RuntimeEventsListener`: bổ sung binding `runtime.session.resource-alert` và `runtime.recording.available` vào hàng đợi quorum `learning.runtime-events`.
- `RuntimeEventHandlerService`:
  - `handleResourceAlert`: chỉ xử lý khi `priority = EXAM` và `action = REPORTED`; cập nhật `cpu_alert_at = detectedAt` và `cpu_ratio = cpuRatio` (scale 4).
  - `handleRecordingAvailable`: đặt `recording_available = true` trên `learning_attempts`.
- `ExamMonitoringService`:
  - `getExamMonitor(examId, userId, isAdmin)`: kiểm tra quyền `INSTRUCTOR`/`TA`/`ADMIN` (`404` người ngoài lớp, `403` sinh viên), tổng hợp toàn bộ `STUDENT` của lớp với lượt thi tương ứng và các đề xuất cộng giờ `PENDING`.
  - `createViewTicket(examId, participantUserId, viewerUserId, isAdmin)`: kiểm tra quyền, kiểm tra phiên đang hoạt động (`ACTIVE`/`LOST`, `sessionId != null`), gọi `TerminalApi.createViewTicket` với `viewerUserId`, không ghi vé vào log.
  - `getAttemptRecording(attemptId, requestingUserId, isAdmin)`: áp dụng đầy đủ quy tắc `BR-M3.11` (`404` người ngoài lớp, `403` SV xem người khác hoặc xem bài thi chưa `PUBLISHED`), gọi `SessionsApi.getRecording`.
- `ExamController`: bổ sung 3 phương thức tương ứng của `ExamsApi`.

## 4. Frontend (`web/src/modules/learning`)

- `api/examApi.ts`: thêm `getExamMonitor`, `createExamViewTicket`, `getAttemptRecording`.
- `components/ExamSessionViewerModal.tsx` (`SCR-28`): hỗ trợ 2 chế độ — xem trực tiếp chỉ đọc (`@xterm/xterm` + WebSocket tới `wsUrl`, không gắn `onData` gửi phím) và phát lại bản ghi (`asciinema-player` từ URL ký).
- `pages/ExamMonitorPage.tsx` (`SCR-27`, route `/exams/:examId/monitor`): bảng giám sát tự làm mới mỗi 10 giây, tóm tắt số liệu, biểu tượng cảnh báo CPU, thanh duyệt đề xuất cộng giờ `PENDING`, hộp thoại cộng giờ / đề xuất cộng giờ, nút mở xem trực tiếp và xem lại bản ghi.
- `components/ExamsTab.tsx`: bổ sung nút **Giám sát** mở `/exams/:examId/monitor` cho giảng viên và trợ giảng.
- Khóa dịch đầy đủ `vi`/`en` trong `web/src/locales/{vi,en}/learning.json`.

## 5. Kiểm thử

- Backend đơn vị (`ExamMonitoringServiceTest` / `ExamControllerTest`): phân quyền `BR-M3.11` (`404` ngoài lớp, `403` sinh viên gọi monitor/view-ticket/xem bản ghi người khác/xem bài thi chưa `PUBLISHED`), `200` khi `PUBLISHED`, `409 SESSION_NOT_ACTIVE`, xử lý `runtime.session.resource-alert` (`EXAM`/`REPORTED` vs `PRACTICE`) và `runtime.recording.available`.
- Backend tích hợp Testcontainers (`ExamMonitoringIntegrationTest`): luồng RabbitMQ `runtime.session.resource-alert` + `content.attempt.step-checked` (`PERIODIC`) + `runtime.recording.available` → `GET /v1/exams/{examId}/monitor`, `POST view-ticket` và `GET /v1/attempts/{attemptId}/recording` (`AC-L2.5`, `AC-L2.6`, `AC-L2.9`, `AC-L2.10`, `BR-M3.11`, `BR-M3.14`, `BR-M3.15`).
- Frontend Vitest (`ExamMonitorPage.test.tsx`): kiểm tra hiển thị `SCR-27`, cảnh báo CPU `AC-L2.10`, tiến độ chấm ngầm `AC-L2.6`, duyệt đề xuất cộng giờ và mở `SCR-28` xem trực tiếp / xem lại bản ghi; `locales.test.ts` AST check.
