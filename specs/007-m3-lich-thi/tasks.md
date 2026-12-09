# Danh sách việc: Kỳ thi — lên lịch có đặt trước, phòng chờ, vào thi, nộp tự động, bù giờ, cộng giờ

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/007-m3-lich-thi/spec.md` |
| Kế hoạch | `specs/007-m3-lich-thi/plan.md` |
| Issue | #45 |

## Giai đoạn 1: Migration V6, Cấu hình và Hợp đồng OpenAPI

- [x] T001 Tạo migration `V6__exams_and_time_adjustments.sql` (bảng `settings` kèm 5 giá trị mặc định, `exams`, `exam_time_adjustments`, cột `learning_attempts.variant_values`, `published_labs.capabilities`) và bổ sung cấu hình `crucible.exams.*` vào `application.yaml`
- [x] T002 Mở rộng `services/learning/api/openapi.yaml` thêm tag `exams` (12 endpoint) và mở rộng `Problem` với `capacity`, `suggestedWindows`

## Giai đoạn 2: Thực thể, Repositories và Xử lý lỗi mở rộng

- [x] T003 [P] Tạo các thực thể và enum (`ExamStatus`, `ExamFeedbackMode`, `ExamEntity`, `ExamTimeAdjustmentType`, `ExamTimeAdjustmentStatus`, `ExamTimeAdjustmentEntity`, `SettingEntity`) và cập nhật `LearningAttemptEntity`, `PublishedLabEntity`
- [x] T004 [P] Tạo `ExamRepository`, `ExamTimeAdjustmentRepository`, `SettingRepository`, mở rộng `LearningAttemptRepository` và hỗ trợ trường mở rộng RFC 9457 (`capacity`, `suggestedWindows`) trong `ProblemException` & `GlobalExceptionHandler`

## Giai đoạn 3: Nghiệp vụ kỳ thi, Đặt trước, Tác vụ định kỳ và Sự kiện

- [x] T005 Hiện thực `ExamSchedulingService` và `ExamReservationSyncService` (`BR-M3.07`, `BR-M3.18`, `AC-L2.1`, `AC-L2.13`, `AC-R2.7`), đồng thời tích hợp đồng bộ đặt trước vào `CsvImportService`, `ClassService` và thông báo trong `NotificationService`
- [x] T006 Hiện thực `ExamParticipationService` (phòng chờ `BR-M3.25`, vào thi `BR-M3.08`/`BR-M3.12`, nộp sớm `BR-M3.13`, cộng giờ & đề xuất `BR-M3.17`) và `ExamController`
- [x] T007 Hiện thực `ExamLifecycleTask`, `AutoSubmitExamsTask` (phát `learning.exam.closed` qua `OutboxPublisher`), mở rộng `DeadlineReminderTask` (`EXAM_STARTING_SOON`), `RuntimeEventsListener` & `RuntimeEventHandlerService` (`runtime.session.lost`, `runtime.session.terminated`) và mở rộng `ContentEventHandlerService` bù giờ tự động (`BR-M3.10`, `BR-M3.16`)

## Giai đoạn 4: Giao diện `SCR-26`, `SCR-13` và Bản địa hóa

- [x] T008 [P] Bổ sung khóa dịch song ngữ `vi`/`en` trong `web/src/locales/{vi,en}/learning.json`
- [x] T009 Tạo `examApi.ts`, `ExamsTab.tsx` (gắn vào `ClassDetailPage.tsx`), `ExamLobbyPage.tsx` (gắn route `exams/:examId/lobby` trong `routes.tsx`)

## Giai đoạn 5: Kiểm thử và Hoàn thiện

- [x] T010 [P] Viết kiểm thử backend (`ExamControllerTest`, `ExamSchedulingTest`, `ExamLifecycleAndSubmissionTest`, `ExamCompensationAndExtraTimeTest`)
- [x] T011 [P] Viết kiểm thử frontend (`ExamsTab.test.tsx`, `ExamLobbyPage.test.tsx`)
- [x] T012 Cập nhật `docs/08-nhat-ky-su-dung-ai.md`, chạy toàn bộ kiểm tra cục bộ và commit trên nhánh `feat/m3-lich-thi`
