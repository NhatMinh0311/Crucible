# Kế hoạch kỹ thuật: Kỳ thi — lên lịch, phòng chờ, vào thi, nộp tự động, bù giờ, cộng giờ

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/007-m3-lich-thi/spec.md` |
| Issue | #45 |
| Phạm vi | `services/learning/`, `web/src/modules/learning/`, `web/src/locales/{vi,en}/learning.json`, `docs/08-nhat-ky-su-dung-ai.md` |

## 1. Thiết kế dữ liệu (Flyway `V6__exams_and_time_adjustments.sql`)

1. Bảng `settings` (seed 5 tham số mặc định của M3 theo `CR-MOD-M3` mục 11.2: `exam.maxDurationMinutes=180`, `exam.autoCompensationMaxMinutes=15`, `exam.extraTimeMaxMinutes=30`, `exam.waitingRoomMinutes=15`, `regrade.defaultWindowDays=7`) để `ExamService` chốt tham số ngay từ nguồn chuẩn và sẵn sàng cho Issue #46 (`SCR-42`).
2. Bảng `exams` theo đúng `CR-MOD-M3` mục 3.1 (kèm cột `lab_profile`, `lab_image`, `lab_capabilities` hoặc tra cứu `published_labs` + lưu `reservation_id`, `reservation_ref`, `reserved_slots`, `shortfall_slots`, `shortfall_reason`, 4 cột chốt `exam.*`, `regrade_window_days`, `status`, `published_at`).
3. Bảng `exam_time_adjustments` (`id`, `exam_id`, `user_id`, `adjustment_type`, `status`, `minutes`, `duration_seconds`, `reason`, `proposed_by`, `approved_by`, `created_at`, `decided_at`).
4. Bổ sung cột `variant_values JSONB` vào `learning_attempts` (mở rộng, tương thích ngược theo nguyên tắc mở rộng rồi thu hẹp) và cột `capabilities JSONB` vào `published_labs`.

## 2. Hợp đồng REST nội bộ (`services/learning/api/openapi.yaml`)

Bổ sung tag `exams` và mở rộng `Problem` (thêm tùy chọn `capacity`, `suggestedWindows`):
- `GET /v1/classes/{classId}/exams`
- `POST /v1/classes/{classId}/exams`
- `GET /v1/exams/{examId}`
- `PATCH /v1/exams/{examId}`
- `DELETE /v1/exams/{examId}`
- `POST /v1/exams/{examId}/reservation-sync`
- `POST /v1/exams/{examId}/connection-check`
- `POST /v1/exams/{examId}/attempts`
- `POST /v1/exams/{examId}/submit`
- `GET /v1/exams/{examId}/time-adjustments`
- `POST /v1/exams/{examId}/time-adjustments`
- `PATCH /v1/exam-time-adjustments/{adjustmentId}`

## 3. Thiết kế Backend (`services/learning`)

- **Domain:** `ExamStatus`, `ExamFeedbackMode`, `ExamEntity`, `ExamTimeAdjustmentType`, `ExamTimeAdjustmentStatus`, `ExamTimeAdjustmentEntity`, `SettingEntity`.
- **Persistence:** `ExamRepository`, `ExamTimeAdjustmentRepository`, `SettingRepository`, mở rộng `LearningAttemptRepository` (`findBySessionId`, `findDueActiveExamAttempts`, `existsActiveOrLostExamAttempt`).
- **Application:**
  - `ExamSchedulingService`: lên lịch, đổi giờ, hủy kỳ thi, kiểm tra thời lượng & hạn vào thi, chốt tham số `settings`, gọi `LabsApi.getLabSummary`, `ReservationsApi` (`createReservation`, `resizeReservation`, `cancelReservation`), `CapacityApi.findCapacityWindows`, xử lý `ProblemException` kèm `capacity` & `suggestedWindows`.
  - `ExamReservationSyncService`: đồng bộ đặt trước khi sĩ số lớp đổi (`BR-M3.18`), gắn vào `CsvImportService` và `ClassService.removeMember`, và phục vụ endpoint `reservation-sync`.
  - `ExamParticipationService`: phòng chờ (`connection-check`), bắt đầu thi (`startExamAttempt`, khóa dòng `FOR UPDATE`, `sessionUntil`, đọc `variant_values`), nộp bài sớm (`submitExamAttempt`), cộng giờ & duyệt đề xuất (`createTimeAdjustment`, `decideTimeAdjustment`, `listTimeAdjustments`).
  - `ExamLifecycleTask` (15s, ShedLock `learning_exam_lifecycle`): chuyển `SCHEDULED -> WAITING_ROOM -> IN_PROGRESS`.
  - `AutoSubmitExamsTask` (15s, ShedLock `learning_auto_submit_exams`): nộp tự động các lượt thi chạm `effective_deadline`, chuyển kỳ thi sang `ENDED` và gọi `OutboxPublisher.publish("learning.exam.closed", ...)`.
  - `RuntimeEventHandlerService` & `RuntimeEventsListener` (hàng đợi quorum `learning.runtime-events` lắng nghe `runtime.session.lost`, `runtime.session.terminated`) + mở rộng `ContentEventHandlerService.handleAttemptResumed` tính bù giờ tự động bằng `event.time - lost_at` (`BR-M3.10`).
  - Mở rộng `DeadlineReminderTask` quét thêm kỳ thi sắp bắt đầu trong 24 giờ (`EXAM_STARTING_SOON`).
  - Mở rộng `NotificationService` với các hàm `notifyExamScheduled`, `notifyExamReservationShortfall`, `notifyExamExtraTimeGranted`, `notifyExtraTimeProposed`.
- **API:** `ExamController` triển khai `ExamsApi` sinh từ OpenAPI; mở rộng `ProblemException` và `GlobalExceptionHandler` hỗ trợ trả trường mở rộng `capacity` và `suggestedWindows` trong phản hồi RFC 9457 (`409 CAPACITY_UNAVAILABLE`).

## 4. Thiết kế Frontend (`web/src/modules/learning`)

- `api/examApi.ts`: bọc `learningApi` cho toàn bộ endpoint kỳ thi.
- `components/ExamsTab.tsx` (`SCR-11` / `SCR-26`): tích hợp thành tab thứ 4 trong `ClassDetailPage.tsx` (danh sách kỳ thi, form lên lịch / đổi giờ kèm hiển thị khung giờ gợi ý khi `CAPACITY_UNAVAILABLE`, cảnh báo thiếu chỗ kèm nút thử lại `reservation-sync`, hủy kỳ thi có xác nhận, quản lý cộng giờ / đề xuất cộng giờ, nút mở phòng chờ cho sinh viên).
- `pages/ExamLobbyPage.tsx` (`SCR-13`, route `/exams/:examId/lobby`): hiển thị mã màn hình `SCR-13`, quy chế thi, đếm ngược tới giờ thi / hết giờ, nút kiểm tra kết nối 5 phút, nút vào thi, nút nộp bài sớm có xác nhận 2 bước.
- Đầy đủ khóa dịch `vi`/`en` trong `web/src/locales/{vi,en}/learning.json`.

## 5. Chiến lược kiểm thử

- Đơn vị: `ExamPolicyTest` (thời lượng, bù giờ tự động có trần, cộng giờ thủ công, mã trạng thái), `ExamControllerTest`.
- Tích hợp Testcontainers PostgreSQL 18.6 + RabbitMQ 4.3:
  - `ExamSchedulingTest` (`AC-L2.1`, `AC-R2.7`, `AC-L2.13`, `BR-M3.07`, `BR-M3.18`).
  - `ExamLifecycleAndSubmissionTest` (`AC-L2.2`, `AC-L2.3`, `AC-L2.7`, `AC-L2.8`, `BR-M3.08`, `BR-M3.09`, `BR-M3.12`, `BR-M3.13`, `BR-M3.25`).
  - `ExamCompensationAndExtraTimeTest` (`AC-L2.4`, `AC-L2.11`, `AC-L2.12`, `BR-M3.10`, `BR-M3.16`, `BR-M3.17`).
- Giao diện Vitest: `ExamsTab.test.tsx`, `ExamLobbyPage.test.tsx` (bao gồm kiểm tra hộp xác nhận 2 bước khi nộp bài sớm `AC-L2.8`, khung giờ gợi ý `CAPACITY_UNAVAILABLE`, `SCR-13`/`SCR-26`).
