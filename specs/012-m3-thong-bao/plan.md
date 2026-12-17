# Kế hoạch: Thông báo trong ứng dụng, hàng đợi email outbox và mẫu song ngữ theo locale

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/012-m3-thong-bao/spec.md` |
| Module | M3 (Học tập và kỳ thi) |
| Ngày lập | 09/12/2026 |

---

## 1. Tóm tắt

Hiện thực hệ thống thông báo trong ứng dụng (`SCR-02`), hàng đợi email `email_outbox` qua `JavaMailSender` (SMTP/Mailpit) và bộ mẫu song ngữ `vi`/`en` theo `locale` người nhận (`L15`, `P05`, `AC-P2.4`, `BR-M3.24`) cho Issues #43 và #44, đồng thời tích hợp trực tiếp vào `AssignmentService` và tác vụ nhắc hạn 24 giờ `DeadlineReminderTask`.

---

## 2. Bối cảnh kỹ thuật

| Mục | Giá trị |
|---|---|
| Ngôn ngữ, phiên bản | Java 25, Spring Boot 4.1.1; React 19, TypeScript strict, Tailwind CSS |
| Thư viện chính | `spring-boot-starter-mail`, Spring Data JPA, Flyway, ShedLock 6.3.0, OpenAPI Generator 7.26.0, `openapi-fetch`, `react-i18next`, Lucide |
| Lưu trữ | PostgreSQL 18.6 (`notifications`, `email_outbox`, `shedlock`) |
| Kiểm thử | JUnit 5 + AssertJ + Mockito, Testcontainers PostgreSQL 18.6, Vitest + React Testing Library |

---

## 3. Kiểm tra theo hiến pháp

| Nguyên tắc | Đạt | Ghi chú |
|---|---|---|
| I. Yêu cầu dẫn từ tài liệu đã duyệt; không còn điểm chưa làm rõ | Có | Theo sát CR-DOC-11 mục 8.2, BR-M3.24, AC-P2.4 |
| II. Hợp đồng: không đổi | Có | Không sửa `contracts/` |
| III. Mỗi `AC-*`, `BR-*` được hiện thực có kiểm thử mang mã | Có | `NotificationTemplateRendererTest`, `NotificationControllerTest`, `NotificationIntegrationTest`, `NotificationsPage.test.tsx` |
| IV. Chỉ sửa mã trong module | Có | Chỉ sửa trong `services/learning/`, `web/src/modules/learning/`, `web/src/locales/`, `specs/006-m3-thong-bao/`, `docs/08-nhat-ky-su-dung-ai.md` |
| V. Bí mật, log, migration, metric theo quy định | Có | Migration mới `V5__notifications_and_email_outbox.sql`; không ghi mật khẩu SMTP cứng ngoài mặc định dev Mailpit không xác thực |

---

## 4. Cấu trúc mã

```text
services/learning/
├── build.gradle.kts                                         # Thêm spring-boot-starter-mail
├── api/openapi.yaml                                         # Thêm tag notifications (GET /v1/notifications, PATCH /{id}/read, POST /read-all)
├── src/main/resources/
│   ├── application.yaml                                     # Cấu hình spring.mail (Mailpit) và chu kỳ gửi email / nhắc hạn
│   └── db/migration/V5__notifications_and_email_outbox.sql  # Bảng notifications (có dedup_key) và email_outbox
├── src/main/java/dev/crucible/learning/
│   ├── api/NotificationController.java                      # Implements NotificationsApi
│   ├── application/
│   │   ├── NotificationTemplateRenderer.java                # Kết xuất song ngữ vi/en cho 14 loại sự kiện (BR-M3.24)
│   │   ├── NotificationService.java                         # Ghi notifications + email_outbox trong cùng transaction, API đọc/đánh dấu đã đọc
│   │   ├── EmailOutboxSenderTask.java                       # Tác vụ định kỳ 5s (@SchedulerLock) gửi email qua JavaMailSender
│   │   ├── DeadlineReminderTask.java                        # Tác vụ định kỳ 15m (@SchedulerLock) nhắc bài tập sắp hết hạn 24h
│   │   └── AssignmentService.java                           # Gọi NotificationService khi tạo bài tập và cấp gia hạn riêng
│   ├── domain/
│   │   ├── NotificationType.java                            # 14 loại sự kiện theo CR-DOC-11 mục 8.2
│   │   ├── EmailOutboxStatus.java                           # PENDING, SENT, FAILED
│   │   ├── NotificationEntity.java
│   │   └── EmailOutboxEntity.java
│   └── infrastructure/persistence/
│       ├── NotificationRepository.java
│       └── EmailOutboxRepository.java
└── src/test/java/dev/crucible/learning/
    ├── application/NotificationTemplateRendererTest.java    # Đơn vị song ngữ vi/en (AC-P2.1, AC-P2.4, BR-M3.24)
    ├── api/NotificationControllerTest.java                  # Controller & cô lập người dùng 404
    └── NotificationIntegrationTest.java                     # Tích hợp PostgreSQL 18.6 (assignment -> outbox -> mail vi/en + reminder idempotent)

web/src/
├── locales/{vi,en}/learning.json                            # Khóa dịch SCR-02 và toàn bộ 14 mẫu thông báo trong ứng dụng
└── modules/learning/
    ├── routes.tsx                                           # Gắn NotificationsPage vào /notifications (SCR-02)
    ├── api/notificationApi.ts                               # Client openapi-fetch
    └── pages/
        ├── NotificationsPage.tsx                            # Màn hình SCR-02
        └── NotificationsPage.test.tsx                       # Kiểm thử Vitest + RTL
```

---

## 5. Dữ liệu

Migration mới `V5__notifications_and_email_outbox.sql`:
- `notifications`: `id UUID PK`, `user_id UUID NOT NULL`, `type VARCHAR(64) NOT NULL`, `title_key VARCHAR(128) NOT NULL`, `body_key VARCHAR(128) NOT NULL`, `params JSONB NOT NULL DEFAULT '{}'::jsonb`, `link_path VARCHAR(255)`, `is_read BOOLEAN NOT NULL DEFAULT FALSE`, `dedup_key VARCHAR(160)`, `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`; chỉ mục `(user_id, created_at DESC)`, `(user_id, is_read, created_at DESC)`, và chỉ mục duy nhất bán phần `uk_notifications_user_dedup (user_id, dedup_key) WHERE dedup_key IS NOT NULL`.
- `email_outbox`: `id UUID PK`, `recipient_email VARCHAR(255) NOT NULL`, `locale VARCHAR(8) NOT NULL DEFAULT 'vi'`, `template_key VARCHAR(128) NOT NULL`, `variables JSONB NOT NULL DEFAULT '{}'::jsonb`, `status VARCHAR(32) NOT NULL DEFAULT 'PENDING'`, `retry_count INT NOT NULL DEFAULT 0`, `last_error TEXT`, `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`, `sent_at TIMESTAMPTZ`; chỉ mục `idx_email_outbox_pending (status, created_at) WHERE status = 'PENDING'`.
