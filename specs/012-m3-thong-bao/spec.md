# Đặc tả: Thông báo trong ứng dụng, hàng đợi email outbox và mẫu song ngữ theo locale

| Thuộc tính | Giá trị |
|---|---|
| Mã | 012-m3-thong-bao |
| Module | M3 (Học tập và kỳ thi) |
| Mốc | MB |
| Trạng thái | Đã duyệt |
| Ngày lập | 09/12/2026 |
| Issue | #43, #44 |
| Tài liệu liên quan | CR-DOC-01 mục 5.3 (L15), mục 5.5 (P05), mục 7.4 (AC-P2.1, AC-P2.4); CR-DOC-03 mục 3.2; CR-DOC-11 mục 8.2, SCR-02; CR-MOD-M3 mục 3.1, 3.2, 4.3 (BR-M3.24), mục 5, 7, 8, 9.2 |
| Yêu cầu ban đầu | "Thông báo trong ứng dụng và email qua outbox (#43); Mẫu thông báo và email hai ngôn ngữ theo locale của người nhận (#44)" |

---

## 1. Mục tiêu

Xây dựng hệ thống thông báo trong ứng dụng (`notifications`, màn hình `SCR-02`) và hàng đợi gửi email bất đồng bộ (`email_outbox` + `EmailOutboxSenderTask` qua SMTP/Mailpit) với đầy đủ bộ mẫu song ngữ tiếng Việt (`vi`) và tiếng Anh (`en`) cho mọi sự kiện M3 tại CR-DOC-11 mục 8.2. Mọi thông báo và email được kết xuất theo ngôn ngữ `locale` đã lưu của người nhận (`BR-M3.24`, `AC-P2.4`), đồng thời tích hợp ngay vào các luồng đã có (giao bài tập mới, cấp gia hạn riêng, nhắc bài tập sắp hết hạn 24 giờ).

---

## 2. Phạm vi

| Thuộc phạm vi | Ngoài phạm vi |
|---|---|
| Bảng `notifications` (có `dedup_key` chống gửi trùng nhắc hạn) và `email_outbox` (`V5__notifications_and_email_outbox.sql`) | Kết nối với các sự kiện kỳ thi, gian lận, phúc khảo (sẽ gọi `NotificationService` sẵn có trong Issue #45, #48) |
| Bộ mẫu thông báo và email song ngữ `vi`/`en` cho toàn bộ 14 loại sự kiện của M3 tại CR-DOC-11 mục 8.2 (`NotificationTemplateRenderer`) | Push notification trình duyệt hoặc SMS |
| API người dùng xem danh sách thông báo (lọc `unreadOnly`, phân trang, đếm số chưa đọc), đánh dấu đã đọc từng mục (`PATCH /v1/notifications/{notificationId}/read`) và đánh dấu đã đọc tất cả (`POST /v1/notifications/read-all`) | |
| Tác vụ định kỳ `EmailOutboxSenderTask` (5 giây, ShedLock) gửi email qua `JavaMailSender` (SMTP/Mailpit) và `DeadlineReminderTask` (15 phút, ShedLock) nhắc bài tập sắp hết hạn trong 24 giờ | |
| Tích hợp phát thông báo + email trong cùng transaction nghiệp vụ cho `AssignmentService` (`ASSIGNMENT_CREATED`, `ASSIGNMENT_EXTENSION_GRANTED`) | |
| Màn hình `SCR-02` (`NotificationsPage.tsx`) thay thế trang `ComingSoon` tại `/notifications` kèm khóa dịch song ngữ `vi`/`en` | |

---

## 3. Câu chuyện người dùng

### US1 — Người dùng xem và đánh dấu đã đọc thông báo trong ứng dụng (Ưu tiên P1; L15, SCR-02)

Là người dùng đã đăng nhập, tôi muốn xem danh sách thông báo của riêng mình trên màn hình `SCR-02`, lọc các thông báo chưa đọc, đánh dấu đã đọc và bấm vào để điều hướng thẳng tới lớp học hoặc đối tượng liên quan.

**Kiểm thử độc lập**: Truy vấn `GET /v1/notifications?unreadOnly=true` trả đúng thông báo chưa đọc và `unreadCount`; gọi `PATCH /v1/notifications/{id}/read` chuyển `isRead = true`; gọi đánh dấu thông báo thuộc người dùng khác nhận `404 NOT_FOUND` (`CR-DOC-03` mục 3.2).

**Kịch bản chấp nhận**:
1. **Cho** người dùng có thông báo chưa đọc và đã đọc, **khi** gọi `GET /v1/notifications?unreadOnly=true`, **thì** chỉ trả các thông báo chưa đọc của chính người dùng đó (mới nhất trước) kèm `unreadCount`.
2. **Cho** người dùng đánh dấu đã đọc một thông báo của mình, **khi** gọi `PATCH /v1/notifications/{notificationId}/read`, **thì** `isRead` đổi sang `true` và `unreadCount` giảm tương ứng.
3. **Cho** người dùng A gửi `PATCH /v1/notifications/{notificationId}/read` với mã thông báo của người dùng B, **thì** hệ thống trả `404 NOT_FOUND` cùng thông điệp với thông báo không tồn tại (`CR-DOC-03` mục 3.2).

---

### US2 — Phát thông báo + email outbox theo đúng ngôn ngữ `locale` người nhận (Ưu tiên P1; L15, P05, AC-P2.4, BR-M3.24)

Là sinh viên hoặc giảng viên dùng giao diện tiếng Việt hoặc tiếng Anh, tôi muốn nhận thông báo và email bằng đúng ngôn ngữ `locale` đã lưu trên tài khoản của mình khi có bài tập mới, được gia hạn riêng hoặc có bài tập sắp đến hạn trong 24 giờ.

**Kiểm thử độc lập**: Lớp có sinh viên A (`locale = vi`) và sinh viên B (`locale = en`); khi giảng viên giao bài tập mới, bảng `email_outbox` có 2 dòng tương ứng `vi` và `en`; khi `EmailOutboxSenderTask` chạy, email gửi cho A viết tiếng Việt và email gửi cho B viết tiếng Anh.

**Kịch bản chấp nhận**:
1. **Cho** lớp có sinh viên dùng `vi` và sinh viên dùng `en`, **khi** giảng viên giao bài tập mới (`POST /v1/classes/{classId}/assignments`), **thì** trong cùng transaction hệ thống ghi `notifications` cho sinh viên đã liên kết tài khoản và `email_outbox` cho toàn bộ sinh viên trong lớp kèm `locale` của từng người (`BR-M3.24`, `AC-P2.4`).
2. **Cho** giảng viên cấp gia hạn riêng cho sinh viên (`POST /v1/assignments/{assignmentId}/extensions`), **thì** hệ thống ghi `notifications` và `email_outbox` (`ASSIGNMENT_EXTENSION_GRANTED`) theo `locale` của sinh viên đó.
3. **Cho** có bài tập sắp hết hạn trong vòng 24 giờ tới, **khi** `DeadlineReminderTask` chạy nhiều lần liên tiếp, **thì** mỗi sinh viên chưa nộp bài chỉ nhận đúng 1 thông báo `ASSIGNMENT_DUE_SOON` (không gửi trùng).
4. **Cho** bảng `email_outbox` có bản ghi `PENDING`, **khi** `EmailOutboxSenderTask` chạy, **thì** tiêu đề và nội dung email được kết xuất theo đúng `locale` (`vi` hoặc `en`, mặc định `vi`), gửi qua `JavaMailSender` và cập nhật `status = SENT`, `sent_at`. Nếu gửi lỗi, tăng `retry_count` và chuyển `FAILED` sau tối đa 5 lần thử.

---

## 4. Yêu cầu

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| **FR-001** | Lưu thông báo trong ứng dụng vào `notifications` (`user_id`, `type`, `title_key`, `body_key`, `params`, `link_path`, `is_read`, `dedup_key`, `created_at`) và hàng đợi email vào `email_outbox` (`recipient_email`, `locale`, `template_key`, `variables`, `status`, `retry_count`, `last_error`, `created_at`, `sent_at`) trong cùng transaction nghiệp vụ. | `L15`, `CR-MOD-M3 mục 3.1, 3.2` |
| **FR-002** | Cung cấp bộ mẫu thông báo và email song ngữ `vi`/`en` đầy đủ cho 14 loại sự kiện của M3 tại CR-DOC-11 mục 8.2; mọi mẫu có cùng tập tham số ở cả hai ngôn ngữ, mặc định `vi` khi `locale` không xác định. | `AC-P2.1`, `AC-P2.4`, `BR-M3.24` |
| **FR-003** | Cung cấp API `GET /v1/notifications`, `PATCH /v1/notifications/{notificationId}/read`, `POST /v1/notifications/read-all` bảo đảm cô lập dữ liệu theo `sub` (`404 NOT_FOUND` với thông báo của người khác). | `CR-DOC-03 mục 3.2`, `CR-MOD-M3 mục 5` |
| **FR-004** | Chạy định kỳ `EmailOutboxSenderTask` (5 giây, ShedLock `learning_email_outbox_sender`) và `DeadlineReminderTask` (15 phút, ShedLock `learning_deadline_reminders`). | `CR-MOD-M3 mục 8` |
| **FR-005** | Hiện thực màn hình `SCR-02` tại `/notifications` (`NotificationsPage.tsx`) với bộ lọc tất cả / chưa đọc, số chưa đọc, đánh dấu đã đọc, điều hướng theo `linkPath`, thời gian theo `Asia/Ho_Chi_Minh` và `ProblemAlert`. | `SCR-02`, `AC-P2.1`, `AC-P2.3` |

---

## 5. Tiêu chí thành công

| Mã | Tiêu chí | Cách đo |
|---|---|---|
| **SC-001** | 100% loại sự kiện thông báo/email có đủ bản dịch `vi` và `en` với cùng tập biến nội suy. | `NotificationTemplateRendererTest` (`AC_P2_1`, `AC_P2_4`, `BR_M3_24`) và `locales.test.ts` |
| **SC-002** | Sinh viên `vi` và `en` nhận đúng ngôn ngữ email tương ứng khi giao bài tập hoặc gia hạn; `DeadlineReminderTask` chạy lại không sinh bản ghi trùng. | `NotificationIntegrationTest` trên PostgreSQL 18.6 (`AC_P2_4`, `BR_M3_24`) |
| **SC-003** | Màn hình `SCR-02` hiển thị, lọc chưa đọc, đánh dấu đã đọc và báo lỗi `ProblemAlert` đúng ngôn ngữ. | `NotificationsPage.test.tsx` và `RoleGate.test.tsx` |

---

## 6. Trường hợp biên

| Trường hợp | Xử lý |
|---|---|
| Sinh viên trong lớp chưa đăng nhập lần đầu (`user_id IS NULL`) khi giảng viên giao bài tập mới | Vẫn ghi `email_outbox` tới `email` của sinh viên theo `locale` mặc định `vi`; bỏ qua ghi `notifications` trong ứng dụng vì chưa có `user_id`. |
| SMTP server tạm thời không phản hồi khi `EmailOutboxSenderTask` chạy | Ghi nhận `last_error`, tăng `retry_count`; giữ `PENDING` để thử lại ở lượt sau và chuyển `FAILED` sau 5 lần thất bại liên tiếp. |
| `locale` lạ hoặc rỗng | Tự động lùi về `vi` theo `BR-M3.24`. |
| Người dùng cố đánh dấu đã đọc thông báo của người khác | Trả `404 NOT_FOUND` cùng thông điệp với thông báo không tồn tại (`CR-DOC-03` mục 3.2). |

---

## 7. Giả định và phụ thuộc

- **SMTP / Mailpit**: Sử dụng cấu hình `spring.mail` trỏ tới `${SMTP_HOST:localhost}:${SMTP_PORT:1025}` (khớp `dev/compose.yaml` Mailpit); kiểm thử tích hợp mock `JavaMailSender`.
- **Module M3 (Issue #40, #42)**: Sử dụng cột `class_members.locale` (đã cập nhật tự động qua `UserAutoEnrollFilter`) và các bảng `assignments`, `assignment_extensions`, `shedlock`.
