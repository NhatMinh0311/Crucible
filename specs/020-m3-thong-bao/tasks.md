# Danh sách việc: Thông báo trong ứng dụng, hàng đợi email outbox và mẫu song ngữ theo locale

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/020-m3-thong-bao/spec.md` |
| Kế hoạch | `specs/020-m3-thong-bao/plan.md` |
| Issue | #43, #44 |

## Giai đoạn 1: Chuẩn bị — Mail starter, Migration và OpenAPI

- [x] T001 Thêm `spring-boot-starter-mail` vào `services/learning/build.gradle.kts`, cấu hình `spring.mail` (Mailpit) trong `application.yaml` và tạo migration `V5__notifications_and_email_outbox.sql` — Kiểm chứng: biên dịch và Flyway/Hibernate validate đạt
- [x] T002 Mở rộng `services/learning/api/openapi.yaml` thêm tag `notifications` (`GET /v1/notifications`, `PATCH /v1/notifications/{notificationId}/read`, `POST /v1/notifications/read-all`) — Kiểm chứng: sinh `NotificationsApi` và kiểu TypeScript thành công

## Giai đoạn 2: Thực thể, Repositories và Bộ mẫu song ngữ (`AC-P2.4`, `BR-M3.24`)

- [x] T003 [P] Tạo `NotificationType`, `EmailOutboxStatus`, `NotificationEntity`, `EmailOutboxEntity`, `NotificationRepository`, `EmailOutboxRepository` — Kiểm chứng: biên dịch sạch
- [x] T004 [P] Viết `NotificationTemplateRenderer` và kiểm thử `NotificationTemplateRendererTest` (`AC_P2_1`, `AC_P2_4`, `BR_M3_24`) cho đủ 14 loại sự kiện song ngữ `vi`/`en` — Kiểm chứng: mọi mẫu đều đủ hai ngôn ngữ và cùng biến nội suy

## Giai đoạn 3: Dịch vụ thông báo, Outbox Email và Nhắc hạn 24h (`L15`, `BR-M3.24`)

- [x] T005 Hiện thực `NotificationService`, `NotificationController`, `EmailOutboxSenderTask` và `DeadlineReminderTask`, đồng thời tích hợp vào `AssignmentService` (`ASSIGNMENT_CREATED`, `ASSIGNMENT_EXTENSION_GRANTED`) — Kiểm chứng: biên dịch sạch
- [x] T006 [P] Viết kiểm thử `NotificationControllerTest` và `NotificationIntegrationTest` (Testcontainers PostgreSQL 18.6) — Kiểm chứng: unit test đạt và integration test biên dịch sạch

## Giai đoạn 4: Giao diện `SCR-02` và bản địa hóa

- [x] T007 [P] Bổ sung khóa dịch song ngữ `vi`/`en` cho `SCR-02` và 14 mẫu thông báo trong `web/src/locales/{vi,en}/learning.json` — Kiểm chứng: `locales.test.ts` đạt
- [x] T008 Tạo `notificationApi.ts`, `NotificationsPage.tsx`, cập nhật `routes.tsx` và viết `NotificationsPage.test.tsx` — Kiểm chứng: `typecheck`, `lint`, `vitest` (gồm `RoleGate.test.tsx`), `build` đạt

## Giai đoạn cuối: Hoàn thiện

- [x] T009 Cập nhật `docs/08-nhat-ky-su-dung-ai.md`, đánh dấu `tasks.md` và commit trên nhánh `feat/m3-thong-bao` — Kiểm chứng: toàn bộ kiểm tra cục bộ xanh
