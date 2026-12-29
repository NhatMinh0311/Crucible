# Kế hoạch kỹ thuật: Tín hiệu gian lận, biên bản, công bố điểm, phúc khảo và bảng điểm

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/024-m3-gian-lan-bang-diem/spec.md` |
| Issue | #48 |
| Phạm vi | `services/learning/`, `web/src/modules/learning/`, `web/src/locales/{vi,en}/learning.json`, `docs/08-nhat-ky-su-dung-ai.md` |

## 1. CSDL (`V8__cheating_incidents_regrades.sql`)

Tạo 5 bảng:
- `cheating_signals` (`id`, `exam_id`, `user_id`, `attempt_id`, `signal_type`, `evidence JSONB`, `detected_at`)
- `incident_reports` (`id`, `exam_id`, `user_id`, `attempt_id`, `cheating_signal_id`, `status`, `proposed_conclusion`, `proposed_reason`, `proposed_by`, `conclusion`, `reason`, `previous_score`, `decided_by`, `created_at`, `decided_at`)
- `regrade_requests` (`id`, `exam_id`, `attempt_id`, `user_id`, `step_id`, `student_reason`, `status`, `ta_comment`, `ta_user_id`, `old_score`, `new_score`, `decision_reason`, `resolved_by`, `created_at`, `resolved_at`, ràng buộc duy nhất `(exam_id, user_id)`)
- `exam_terminal_connections` (phục vụ dò `DUAL_IP` bền vững qua khởi động lại)
- `exam_terminal_commands` (phục vụ dò `COMMAND_SIMILARITY` theo cửa sổ trượt)

## 2. Hợp đồng OpenAPI (`services/learning/api/openapi.yaml`, bản `0.8.0`)

Bổ sung 9 endpoint:
- `POST /v1/exams/{examId}/publish`
- `GET /v1/exams/{examId}/cheating-signals`
- `POST /v1/exams/{examId}/incident-reports`
- `PATCH /v1/incident-reports/{reportId}`
- `GET /v1/exams/{examId}/regrade-requests`
- `POST /v1/exams/{examId}/regrade-requests`
- `PATCH /v1/regrade-requests/{requestId}`
- `GET /v1/classes/{classId}/gradebook`
- `GET /v1/classes/{classId}/gradebook/csv`

## 3. Backend (`services/learning`)

- `RuntimeEventsListener` & `RuntimeEventHandlerService`: bổ sung binding `runtime.terminal.connected` & `runtime.terminal.input-line`, ủy quyền cho `CheatingDetectionService`.
- `CheatingDetectionService`: phát hiện `VARIANT_LEAK`, `LARGE_PASTE`, `COMMAND_SIMILARITY`, `DUAL_IP` (`BR-M3.19`).
- `IntegrityAndRegradeService`: công bố điểm `publishExam`, danh sách tín hiệu & biên bản, đề xuất/quyết định biên bản (gọi `AttemptsApi.adjustScore` khi `VOIDED`), gửi/góp ý/quyết định phúc khảo (gọi `AttemptsApi.adjustScore` khi `APPROVED`).
- `GradebookService`: tổng hợp bảng điểm lớp (bài tập + kỳ thi) và xuất CSV UTF-8 BOM.
- Cập nhật `ExamMonitoringService` để điền `cheatingSignalCount` thực tế từ `CheatingSignalRepository`.
- `IntegrityController` & `GradebookController` (hoặc tích hợp sạch theo tag OpenAPI).

## 4. Frontend (`web/src/modules/learning`)

- `api/integrityApi.ts`: bọc `learningApi` cho 9 endpoint mới.
- `pages/ExamIntegrityPage.tsx` (`SCR-29`, route `/exams/:examId/integrity`): danh sách tín hiệu gian lận kèm bằng chứng JSON, đề xuất biên bản (TA), lập/quyết định biên bản (`DISMISSED`/`WARNED`/`VOIDED`, GV).
- `components/GradebookTab.tsx` (`SCR-30`, tab thứ 5 trong `ClassDetailPage.tsx`): bảng điểm tổng hợp, nút xuất CSV, nút công bố điểm kỳ thi có xác nhận, quản lý yêu cầu phúc khảo (góp ý TA, duyệt/từ chối GV).
- `pages/ExamResultPage.tsx` (`SCR-14`, route `/exams/:examId/result`): màn hình sinh viên xem kết quả kỳ thi sau khi `PUBLISHED`, phát lại bản ghi phiên thi của mình (`SCR-28` modal), gửi và theo dõi trạng thái yêu cầu phúc khảo.
- Bổ sung liên kết `SCR-29` trên `ExamMonitorPage` & `ExamsTab`, liên kết `SCR-14` trên `ExamsTab` (khi `PUBLISHED`), đủ khóa dịch `vi`/`en`.
