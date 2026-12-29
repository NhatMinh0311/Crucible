# Danh sách việc: Tín hiệu gian lận, biên bản, công bố điểm, phúc khảo và bảng điểm

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/024-m3-gian-lan-bang-diem/spec.md` |
| Kế hoạch | `specs/024-m3-gian-lan-bang-diem/plan.md` |
| Issue | #48 |

- [x] T001 Tạo migration `V8__cheating_incidents_regrades.sql` và mở rộng `services/learning/api/openapi.yaml` (9 endpoint, bản `0.8.0`)
- [x] T002 Tạo các thực thể và repositories (`CheatingSignal*`, `IncidentReport*`, `RegradeRequest*`, `ExamTerminalConnection*`, `ExamTerminalCommand*`)
- [x] T003 Hiện thực `CheatingDetectionService` (`BR-M3.19`, `AC-L3.1`) và nối `runtime.terminal.connected`/`input-line` vào `RuntimeEventsListener` & `RuntimeEventHandlerService`; nối `cheatingSignalCount` vào `ExamMonitoringService`
- [x] T004 Hiện thực `IntegrityAndRegradeService`, `GradebookService`, `NotificationService` (các hàm thông báo công bố/biên bản/phúc khảo) và controllers
- [x] T005 Xây dựng giao diện `SCR-29` (`ExamIntegrityPage`), `SCR-30` (`GradebookTab`), `SCR-14` (`ExamResultPage`), API client `integrityApi.ts`, routes và khóa dịch `vi`/`en`
- [x] T006 Viết kiểm thử backend (đơn vị + Testcontainers `IntegrityAndGradebookIntegrationTest`) và frontend (`GradebookTab.test.tsx`, `ExamIntegrityPage.test.tsx`), chạy kiểm tra cục bộ, cập nhật `docs/08-nhat-ky-su-dung-ai.md`, commit và push
