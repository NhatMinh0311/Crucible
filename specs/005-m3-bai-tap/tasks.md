# Danh sách việc: Bài tập có thời hạn, chính sách nộp muộn, gia hạn riêng và cảnh báo tải cao điểm

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/005-m3-bai-tap/spec.md` |
| Kế hoạch | `specs/005-m3-bai-tap/plan.md` |
| Issue | #42 |

## Giai đoạn 1: Chuẩn bị — Migration, ShedLock và OpenAPI

- [x] T001 Thêm dependency ShedLock vào `services/learning/build.gradle.kts`, cấu hình tham số tải cao điểm trong `application.yaml` và tạo migration `V4__assignments_and_extensions.sql` (bảng `assignments`, `assignment_extensions`, `shedlock`) — Kiểm chứng: Flyway và Hibernate `ddl-auto: validate` đạt
- [x] T002 Mở rộng `services/learning/api/openapi.yaml` thêm tag `assignments` và 5 endpoint (`GET/POST /v1/classes/{classId}/assignments`, `PATCH /v1/assignments/{assignmentId}`, `POST /v1/assignments/{assignmentId}/extensions`, `POST /v1/assignments/{assignmentId}/attempts`) — Kiểm chứng: `./gradlew generateServerApi` sinh `AssignmentsApi` và `npm run gen:api` sinh kiểu TypeScript thành công

## Giai đoạn 2: Nền tảng dùng chung — Thực thể miền và Repositories

- [x] T003 [P] Tạo `LatePolicy`, `AssignmentEntity`, `AssignmentExtensionEntity` trong `services/learning/src/main/java/dev/crucible/learning/domain/` — Kiểm chứng: biên dịch không lỗi
- [x] T004 [P] Tạo `AssignmentRepository`, `AssignmentExtensionRepository`, mở rộng `LearningAttemptRepository` và tạo `SchedulingConfig` (ShedLock) trong `services/learning/src/main/java/dev/crucible/learning/infrastructure/` — Kiểm chứng: biên dịch không lỗi

## Giai đoạn 3: US3 — Tính điểm nộp muộn và cập nhật từ sự kiện M2 (`AC-L1.4`, `BR-M3.04`)

- [x] T005 [P] [US3] Viết kiểm thử đơn vị `AssignmentScoringTest` (`AC_L1_4`, `BR_M3_04`) trong `services/learning/src/test/java/dev/crucible/learning/application/AssignmentScoringTest.java` — Kiểm chứng: kiểm thử bao phủ mọi mốc muộn và điểm cao nhất
- [x] T006 [US3] Hiện thực `AssignmentScoringPolicy` và tích hợp tính `late_days`, `final_score` vào `ContentEventHandlerService` khi nhận `content.attempt.graded` cho lượt `ASSIGNMENT` — Kiểm chứng: `AssignmentScoringTest` và `ContentEventHandlerServiceTest` đạt

## Giai đoạn 4: US1 & US2 — Quản lý bài tập, cảnh báo tải, gia hạn, tạo lượt đồng thời và tự động nộp (`AC-L1.2`, `AC-L1.3`, `AC-L1.6`)

- [x] T007 [US1] [US2] Hiện thực `AssignmentService`, `AssignmentController` và `AutoSubmitAssignmentsTask` trong `services/learning/src/main/java/dev/crucible/learning/` — Kiểm chứng: biên dịch sạch
- [x] T008 [P] [US1] [US2] Viết kiểm thử `AssignmentControllerTest` cho phân quyền `404`/`403`, kiểm tra đầu vào `400`, và phản hồi `202` cảnh báo tải — Kiểm chứng: kiểm thử controller đạt
- [x] T009 [P] [US2] [US3] Viết kiểm thử tích hợp `AssignmentDeadlineTest` (`AC_L1_2`, `AC_L1_4`, `BR_M3_02`, `BR_M3_04`) trong `services/learning/src/test/java/dev/crucible/learning/AssignmentDeadlineTest.java` — Kiểm chứng: biên dịch và đạt trên CI Testcontainers
- [x] T010 [P] [US2] Viết kiểm thử tích hợp đồng thời `AssignmentConcurrencyTest` (`AC_L1_3`, `BR_M3_03`, 10 luồng đồng thời) trong `services/learning/src/test/java/dev/crucible/learning/AssignmentConcurrencyTest.java` — Kiểm chứng: biên dịch và đạt trên CI Testcontainers
- [x] T011 [P] [US1] Viết kiểm thử tích hợp `AssignmentCapacityWarningTest` (`AC_L1_6`, `BR_M3_06`) trong `services/learning/src/test/java/dev/crucible/learning/AssignmentCapacityWarningTest.java` — Kiểm chứng: biên dịch và đạt trên CI Testcontainers

## Giai đoạn 5: Giao diện người dùng M3 (`SCR-11`, `SCR-22`)

- [x] T012 [P] Bổ sung khóa dịch song ngữ `vi`/`en` cho bài tập, gia hạn, cảnh báo tải và mã lỗi `ASSIGNMENT_CLOSED`, `ATTEMPT_LIMIT` trong `web/src/locales/{vi,en}/learning.json` — Kiểm chứng: `locales.test.ts` đạt
- [x] T013 [P] Tạo `web/src/modules/learning/api/assignmentApi.ts` dùng `learningApi` (`openapi-fetch`) — Kiểm chứng: `npm run typecheck` đạt
- [x] T014 Xây dựng `AssignmentsTab.tsx`, tích hợp vào `ClassDetailPage.tsx` và viết kiểm thử `AssignmentsTab.test.tsx` — Kiểm chứng: `npm run typecheck`, `lint`, `test`, `build` đạt

## Giai đoạn cuối: Hoàn thiện

- [x] T015 Cập nhật nhật ký AI `docs/08-nhat-ky-su-dung-ai.md`, đánh dấu hoàn thành `tasks.md`, chạy toàn bộ kiểm tra cục bộ và commit trên nhánh `feat/m3-bai-tap` — Kiểm chứng: toàn bộ kiểm tra cục bộ xanh
