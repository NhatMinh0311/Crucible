# Kế hoạch: Bài tập có thời hạn, chính sách nộp muộn, gia hạn riêng và cảnh báo tải cao điểm

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/005-m3-bai-tap/spec.md` |
| Module | M3 (Học tập và kỳ thi) |
| Ngày lập | 08/12/2026 |

---

## 1. Tóm tắt

Hiện thực chức năng **L03 — Bài tập** (`AC-L1.2`, `AC-L1.3`, `AC-L1.4`, `AC-L1.6`, `BR-M3.02`–`BR-M3.04`, `BR-M3.06`) trong `services/learning` và `web/src/modules/learning`:
- Tạo migration Flyway `V4__assignments_and_extensions.sql` cho bảng `assignments`, `assignment_extensions` và bảng khóa phân tán `shedlock`.
- Mở rộng `services/learning/api/openapi.yaml` thêm tag `assignments` với 5 endpoint theo `CR-MOD-M3` mục 5 (`GET/POST /v1/classes/{classId}/assignments`, `PATCH /v1/assignments/{assignmentId}`, `POST /v1/assignments/{assignmentId}/extensions`, `POST /v1/assignments/{assignmentId}/attempts`).
- Hiện thực nghiệp vụ ước tính tải cao điểm 3 giờ trước hạn nộp gọi `CapacityApi.getCapacity` (trừ bài tập chồng lấn cùng `profile`), trả `202 Accepted` kèm `capacityWarning` khi chưa xác nhận; khóa dòng `SELECT ... FOR UPDATE` chống vượt `max_attempts` đồng thời; tính phạt nộp muộn trong `ContentEventHandlerService`; tác vụ định kỳ `AutoSubmitAssignmentsTask` dùng ShedLock gọi `AttemptsApi.submitAttempt`; và giao diện tab Bài tập (`SCR-11`, `SCR-22`).

---

## 2. Bối cảnh kỹ thuật

| Mục | Giá trị |
|---|---|
| Ngôn ngữ, phiên bản | Java 25, Spring Boot 4.1.1 (Backend); React 19, TypeScript strict, Tailwind CSS (Frontend) |
| Thư viện chính | Spring Data JPA, Flyway, ShedLock (`net.javacrumbs.shedlock:shedlock-spring:6.3.0`, `shedlock-provider-jdbc-template:6.3.0`), OpenAPI Generator 7.26.0, `openapi-fetch`, `react-i18next`, Lucide |
| Lưu trữ | PostgreSQL 18.6 (`assignments`, `assignment_extensions`, `learning_attempts`, `shedlock`) |
| Kiểm thử | Đơn vị (JUnit 5, AssertJ, Mockito), Tích hợp (`@SpringBootTest` + Testcontainers PostgreSQL 18.6 & RabbitMQ 4.3, gồm kiểm thử đa luồng `ExecutorService`), Giao diện (Vitest + React Testing Library) |
| Ràng buộc | Thời gian lưu UTC (`TIMESTAMPTZ`), hiển thị `Asia/Ho_Chi_Minh`; phản hồi lỗi RFC 9457 kèm `code` và `traceId`; người ngoài lớp nhận `404 NOT_FOUND` cùng thông điệp với đối tượng không tồn tại (`CR-DOC-03` mục 3.2) |

---

## 3. Kiểm tra theo hiến pháp

| Nguyên tắc | Đạt | Ghi chú |
|---|---|---|
| I. Yêu cầu dẫn từ tài liệu đã duyệt; không còn điểm chưa làm rõ | Có | Đã xác nhận 3 điểm làm rõ với chủ module (công thức tải chồng lấn, `202 Accepted` cho cảnh báo tải, upsert gia hạn cập nhật `effective_deadline`) |
| II. Hợp đồng: không đổi, hoặc thay đổi được tách thành pull request riêng | Có | Không sửa `contracts/` hay bảng mã lỗi `CR-DOC-03` mục 3.4; dùng sẵn `ASSIGNMENT_CLOSED`, `ATTEMPT_LIMIT`, `CapacityApi.getCapacity`, `AttemptsApi.createAttempt`, `AttemptsApi.submitAttempt` |
| III. Mỗi `AC-*`, `BR-*` được hiện thực có kiểm thử mang mã | Có | `AssignmentScoringTest` (`AC_L1_4`, `BR_M3_04`), `AssignmentDeadlineTest` (`AC_L1_2`, `BR_M3_02`), `AssignmentConcurrencyTest` (`AC_L1_3`, `BR_M3_03`), `AssignmentCapacityWarningTest` (`AC_L1_6`, `BR_M3_06`), `AssignmentsTab.test.tsx` |
| IV. Chỉ sửa mã trong module; phụ thuộc module khác được ghi ở mục 7 | Có | Chỉ sửa trong `services/learning/`, `web/src/modules/learning/`, `web/src/locales/`, `specs/005-m3-bai-tap/`, `docs/08-nhat-ky-su-dung-ai.md` |
| V. Bí mật, log, migration, metric theo quy định | Có | Migration mới `V4__assignments_and_extensions.sql`, không sửa `V1`–`V3`; không ghi bí mật, log `WARN` khi gọi M1/M2 gặp lỗi |

---

## 4. Cấu trúc mã

```text
services/learning/
├── build.gradle.kts                                         # Thêm ShedLock (shedlock-spring, shedlock-provider-jdbc-template)
├── api/openapi.yaml                                         # Thêm tag assignments và 5 endpoint L03
├── src/main/resources/
│   ├── application.yaml                                     # Thêm tham số cấu hình ước tính tải cao điểm (window-hours=3, peak-ratio=0.5) và chu kỳ auto-submit
│   └── db/migration/V4__assignments_and_extensions.sql      # Bảng assignments, assignment_extensions, shedlock
├── src/main/java/dev/crucible/learning/
│   ├── api/AssignmentController.java                        # Implements AssignmentsApi
│   ├── application/
│   │   ├── AssignmentScoringPolicy.java                     # Hàm thuần tính late_days và final_score (BR-M3.04)
│   │   ├── AssignmentService.java                           # Giao/sửa bài tập, cảnh báo tải, gia hạn, tạo lượt (FOR UPDATE)
│   │   ├── AutoSubmitAssignmentsTask.java                   # Tác vụ định kỳ @SchedulerLock gọi submitAttempt sang M2
│   │   └── ContentEventHandlerService.java                  # Bổ sung tính late_days và final_score khi nhận content.attempt.graded cho ASSIGNMENT
│   ├── domain/
│   │   ├── AssignmentEntity.java
│   │   ├── AssignmentExtensionEntity.java
│   │   └── LatePolicy.java                                  # REJECT, ALLOW_LATE
│   └── infrastructure/
│       ├── persistence/
│       │   ├── AssignmentRepository.java
│       │   ├── AssignmentExtensionRepository.java
│       │   └── LearningAttemptRepository.java               # Thêm truy vấn quét lượt quá hạn và cập nhật effective_deadline
│       └── scheduling/SchedulingConfig.java                 # Cấu hình ShedLock JdbcTemplateLockProvider
└── src/test/java/dev/crucible/learning/
    ├── application/AssignmentScoringTest.java               # Đơn vị AC-L1.4, BR-M3.04
    ├── api/AssignmentControllerTest.java                    # Controller & phân quyền 404/403/400/202
    ├── AssignmentDeadlineTest.java                          # Tích hợp AC-L1.2, BR-M3.02 + AutoSubmitAssignmentsTask
    ├── AssignmentConcurrencyTest.java                       # Tích hợp 10 luồng đồng thời AC-L1.3, BR-M3.03
    └── AssignmentCapacityWarningTest.java                   # Tích hợp AC-L1.6, BR-M3.06 (vượt M1, trùng lịch, vượt trần lớp, 501 fallback)

web/src/
├── locales/{vi,en}/learning.json                            # Khóa dịch tab bài tập, cảnh báo tải, gia hạn và mã lỗi ASSIGNMENT_CLOSED, ATTEMPT_LIMIT
└── modules/learning/
    ├── api/assignmentApi.ts                                 # Client sinh kiểu từ learningApi (openapi-fetch)
    ├── components/
    │   ├── AssignmentsTab.tsx                               # Giao diện SCR-11 (SV) và SCR-22 (GV/TG)
    │   └── AssignmentsTab.test.tsx                          # Kiểm thử Vitest + RTL
    └── pages/ClassDetailPage.tsx                            # Tích hợp tab Bài tập cạnh Thành viên và Lộ trình
```

---

## 5. Lựa chọn kỹ thuật

| Vấn đề | Lựa chọn | Lý do | Phương án khác đã xét |
|---|---|---|---|
| Phản hồi cảnh báo tải khi giảng viên chưa xác nhận | HTTP `202 Accepted` với body `{ saved: false, capacityWarning: {...} }`; gửi lại `confirmCapacityWarning = true` để lưu (`201`/`200`) | Không cần thêm mã lỗi mới ngoài bảng `CR-DOC-03` mục 3.4; đúng ngữ nghĩa REST khi yêu cầu chờ xác nhận bổ sung | Trả `409 CAPACITY_WARNING` (phải sửa hợp đồng `CR-DOC-03`) |
| Khóa đồng thời chống vượt `max_attempts` | `@Lock(LockModeType.PESSIMISTIC_WRITE)` trên dòng `class_members` của sinh viên + ràng buộc `uk_learning_attempts_number` | Đúng thiết kế `CR-MOD-M3` mục 3.2 và `BR-M3.03`, đảm bảo 10 luồng đồng thời cùng sinh viên chỉ tạo đúng `max_attempts` lượt | Khóa lạc quan hoặc chỉ dựa vào unique constraint (dễ gọi thừa `createAttempt` sang M2 trước khi bị DB từ chối) |
| Tính `late_days` và `final_score` | Tách thành lớp miền thuần `AssignmentScoringPolicy` (`ceil((submittedAt - baseDueAt) / 86400s)`, làm tròn `HALF_UP` 2 chữ số, chặn dưới `0.00`) | Dễ kiểm thử đơn vị toàn diện cho `AC-L1.4` và tái sử dụng giữa `ContentEventHandlerService` và truy vấn xem bài tập | Nhúng trực tiếp trong `ContentEventHandlerService` |
| Tác vụ nộp tự động | `AutoSubmitAssignmentsTask` với `@Scheduled` + `@SchedulerLock(name = "learning_auto_submit_assignments")` trên bảng `shedlock` | Khớp `CR-MOD-M3` mục 8, an toàn khi mở rộng nhiều bản sao; tách hàm `processOverdueAssignments()` để gọi trực tiếp trong kiểm thử tích hợp mà không cần ngủ chờ cron | Chỉ dùng `@Scheduled` không khóa phân tán |

---

## 6. Dữ liệu

Migration mới `V4__assignments_and_extensions.sql` (chỉ thêm bảng mới, không sửa `V1`–`V3`):
- `assignments`: `id UUID PK`, `class_id UUID FK -> classes(id) ON DELETE CASCADE`, `lab_id UUID NOT NULL`, `version_id UUID`, `title VARCHAR(255) NOT NULL`, `description TEXT`, `due_at TIMESTAMPTZ NOT NULL`, `max_attempts INT NOT NULL DEFAULT 1 CHECK (max_attempts >= 1)`, `late_policy VARCHAR(32) NOT NULL DEFAULT 'REJECT'`, `late_penalty_per_day NUMERIC(5, 4) NOT NULL DEFAULT 0 CHECK (late_penalty_per_day >= 0 AND late_penalty_per_day <= 1)`, `max_late_days INT NOT NULL DEFAULT 0 CHECK (max_late_days >= 0)`, `created_at TIMESTAMPTZ`, `updated_at TIMESTAMPTZ`. Chỉ mục `(class_id, due_at)` và `(due_at)` phục vụ truy vấn bài tập trùng khung 3 giờ cao điểm.
- `assignment_extensions`: `id UUID PK`, `assignment_id UUID FK -> assignments(id) ON DELETE CASCADE`, `user_id UUID NOT NULL`, `extended_due_at TIMESTAMPTZ NOT NULL`, `reason TEXT NOT NULL`, `granted_by UUID NOT NULL`, `created_at TIMESTAMPTZ`, ràng buộc `CONSTRAINT uk_assignment_extensions_user UNIQUE (assignment_id, user_id)`.
- `shedlock`: `name VARCHAR(64) PK`, `lock_until TIMESTAMPTZ NOT NULL`, `locked_at TIMESTAMPTZ NOT NULL`, `locked_by VARCHAR(255) NOT NULL`.

---

## 7. Hợp đồng và phụ thuộc

| Hạng mục | Nội dung |
|---|---|
| API, sự kiện dùng tới | `CapacityApi.getCapacity` (`contracts/runtime-api.yaml`); `AttemptsApi.createAttempt`, `AttemptsApi.submitAttempt`, `LabsApi.getLabSummary` (`contracts/content-api.yaml`); sự kiện `content.attempt.graded` (`contracts/events.asyncapi.yaml`) |
| Thay đổi hợp đồng | Không có |
| Phụ thuộc module khác | M1 `getCapacity` có thể trả `501 NOT_IMPLEMENTED` ở chế độ `docker` -> ghi log `WARN` và tiếp tục kiểm tra giới hạn phiên đồng thời của lớp; kiểm thử tích hợp dùng `@MockitoBean` cho `CapacityApi` và `AttemptsApi` |

---

## 8. Kiểm thử và kiểm chứng

| Mức | Nội dung | Mã tiêu chí |
|---|---|---|
| Đơn vị | `AssignmentScoringTest`: đúng hạn, muộn 1 giây (1 ngày), đúng 24 giờ (1 ngày), 24 giờ + 1 giây (2 ngày), trừ vượt 100% về 0, nhiều lượt chọn điểm cao nhất; `AssignmentControllerTest`: phân quyền 404/403, đầu vào 400, phản hồi 202 cảnh báo tải | `AC-L1.4`, `BR-M3.04`, `AC-L1.6` |
| Tích hợp (PostgreSQL 18.6 + RabbitMQ 4.3) | `AssignmentDeadlineTest`: quá hạn `REJECT`/`ALLOW_LATE` trả `409 ASSIGNMENT_CLOSED`, gia hạn riêng mở lại và cập nhật `effective_deadline`, `AutoSubmitAssignmentsTask` gọi `submitAttempt`, sự kiện `content.attempt.graded` tính điểm phạt và chọn điểm cao nhất | `AC-L1.2`, `AC-L1.4`, `BR-M3.02`, `BR-M3.04` |
| Tích hợp đồng thời | `AssignmentConcurrencyTest`: 10 luồng đồng thời của cùng sinh viên gọi `POST /v1/assignments/{id}/attempts` khi `max_attempts = 2` -> đúng 2 lượt tạo (`201`) và 8 luồng nhận `409 ATTEMPT_LIMIT` | `AC-L1.3`, `BR-M3.03` |
| Tích hợp cảnh báo tải | `AssignmentCapacityWarningTest`: vượt `availableSlots` M1, bị trừ bởi bài tập khác trùng khung 3 giờ cùng `profile`, vượt `classes.max_concurrent_sessions`, xác nhận `confirmCapacityWarning = true` lưu thành công, đổi hạn nộp (`PATCH`) ước tính lại, M1 trả `501` fallback an toàn | `AC-L1.6`, `BR-M3.06` |
| Giao diện | `AssignmentsTab.test.tsx` + `locales.test.ts`: hiển thị `ProblemAlert` khi lỗi, hiển thị hộp cảnh báo tải kèm nút xác nhận lưu, gia hạn riêng, định dạng giờ `Asia/Ho_Chi_Minh`, đầy đủ khóa dịch `vi`/`en` | `AC-L1.6`, `AC-P2.1`, `AC-P2.3` |
