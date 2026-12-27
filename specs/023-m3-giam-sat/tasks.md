# Danh sách việc: Giám sát kỳ thi, xem trực tiếp terminal và xem lại bản ghi

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/023-m3-giam-sat/spec.md` |
| Kế hoạch | `specs/023-m3-giam-sat/plan.md` |
| Issue | #47 |

- [x] T001 Mở rộng `services/learning/api/openapi.yaml` thêm `GET /v1/exams/{examId}/monitor`, `POST /v1/exams/{examId}/participants/{userId}/view-ticket`, `GET /v1/attempts/{attemptId}/recording` và schemas liên quan
- [x] T002 Bổ sung binding & xử lý `runtime.session.resource-alert` (`BR-M3.15`) và `runtime.recording.available` (`L08`) trong `RuntimeEventsListener` & `RuntimeEventHandlerService`
- [x] T003 Hiện thực `ExamMonitoringService` (`BR-M3.11`, `BR-M3.14`, `BR-M3.15`) và gắn 3 endpoint vào `ExamController`
- [x] T004 Bổ sung API client trong `examApi.ts`, khóa dịch `vi`/`en`, `ExamSessionViewerModal` (`SCR-28`), `ExamMonitorPage` (`SCR-27`), route `/exams/:examId/monitor` và nút Giám sát trong `ExamsTab`
- [x] T005 Viết kiểm thử backend (`ExamMonitoringServiceTest`, `ExamMonitoringIntegrationTest`) và frontend (`ExamMonitorPage.test.tsx`)
- [x] T006 Chạy kiểm tra cục bộ (`compileTestJava`, unit tests, `oxlint`, Vitest), cập nhật `docs/08-nhat-ky-su-dung-ai.md`, commit và push nhánh `feat/m3-giam-sat`
