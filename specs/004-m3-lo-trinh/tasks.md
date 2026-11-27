# Danh sách việc: Lộ trình luyện tập, điều kiện tiên quyết và bắt đầu bài qua content-api

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/004-m3-lo-trinh/spec.md` |
| Kế hoạch | `specs/004-m3-lo-trinh/plan.md` |
| Issue | #41 |

## Giai đoạn 1: CSDL và Đặc tả OpenAPI nội bộ

- [x] T001 Tạo migration Flyway `V3__learning_paths_and_attempts.sql` tạo các bảng `published_labs`, `learning_paths`, `learning_path_items`, `learning_attempts` trong `services/learning/src/main/resources/db/migration/` — Kiểm chứng: biên dịch và khớp ERD CR-MOD-M3 mục 3
- [x] T002 Mở rộng `services/learning/api/openapi.yaml` bổ sung các endpoint `GET /v1/classes/{classId}/learning-paths`, `PUT /v1/classes/{classId}/learning-paths`, `POST /v1/learning-path-items/{itemId}/attempts`, `GET /v1/published-labs` — Kiểm chứng: `./gradlew generateServerApi` sinh `LearningPathsApi` thành công

## Giai đoạn 2: Thực thể miền và Repositories

- [x] T003 [P] Tạo các thực thể miền và enum: `PublishedLabEntity`, `LearningPathEntity`, `LearningPathItemEntity`, `LearningAttemptEntity`, `AttemptContextType`, `LearningAttemptState` trong `services/learning/src/main/java/dev/crucible/learning/domain/` — Kiểm chứng: biên dịch không lỗi
- [x] T004 [P] Tạo các JPA repositories: `PublishedLabRepository`, `LearningPathRepository`, `LearningPathItemRepository`, `LearningAttemptRepository` trong `services/learning/src/main/java/dev/crucible/learning/infrastructure/persistence/` — Kiểm chứng: biên dịch không lỗi

## Giai đoạn 3: Đồng bộ sự kiện từ M2 (`content.lab.published`, `content.attempt.*`)

- [x] T005 [P] [US3] Viết kiểm thử `ContentEventHandlerServiceTest` cho xử lý sự kiện `content.lab.published`, `content.attempt.step-checked`, `content.attempt.resumed`, `content.attempt.graded` — Kiểm chứng: kiểm thử hoàn thành
- [x] T006 [US3] Hiện thực `ContentEventHandlerService` và `ContentEventsListener` (kết hợp `InboxGuard`) trong `services/learning/src/main/java/dev/crucible/learning/` — Kiểm chứng: kiểm thử T005 đạt

## Giai đoạn 4: US1 & US2 — Quản lý lộ trình và bắt đầu lượt làm bài có kiểm tra tiên quyết (`AC-L1.1`, `BR-M3.01`)

- [x] T007 [P] [US1] [US2] Viết kiểm thử `LearningPathServiceTest` kiểm tra thiết lập và cập nhật lộ trình (bảo toàn mã chặng), kiểm tra tiên quyết (`403 PREREQUISITE_NOT_MET`), người ngoài lớp (`404 NOT_FOUND`), giảng viên/trợ giảng gọi bắt đầu bài (`403 FORBIDDEN`), gọi `createAttempt` sang M2 và chuyển tiếp lỗi `402`/`409` (`AC_L1_1`, `BR_M3_01`) — Kiểm chứng: kiểm thử hoàn thành
- [x] T008 [US1] [US2] Hiện thực `LearningPathService` trong `services/learning/src/main/java/dev/crucible/learning/application/` — Kiểm chứng: kiểm thử T007 đạt
- [x] T009 [P] [US1] [US2] Viết kiểm thử `LearningPathControllerTest` cho các ca thành công và từ chối 403 trên các endpoint lộ trình — Kiểm chứng: kiểm thử hoàn thành
- [x] T010 [US1] [US2] Hiện thực `LearningPathController` implements `LearningPathsApi` trong `services/learning/src/main/java/dev/crucible/learning/api/` — Kiểm chứng: kiểm thử T009 đạt
- [x] T010b [US1] [US2] [US3] Viết kiểm thử tích hợp `LearningPathIntegrationTest` (`@SpringBootTest` + `TestcontainersConfiguration` PostgreSQL 18.6 & RabbitMQ 4.3) kiểm tra luồng đầu cuối đồng bộ sự kiện M2, cập nhật lộ trình bảo toàn tiến độ, `403 PREREQUISITE_NOT_MET`, `404 NOT_FOUND` cho người ngoài lớp và lỗi đầu vào RFC 9457 — Kiểm chứng: CI `learning` đạt

## Giai đoạn 5: Giao diện người dùng M3 (`SCR-11`, `SCR-22`)

- [x] T011 [P] Bổ sung khóa dịch song ngữ cho lộ trình luyện tập và lỗi `PREREQUISITE_NOT_MET`, `QUOTA_EXHAUSTED`, `SESSION_LIMIT`, `LAB_NOT_PUBLISHED` trong `web/src/locales/{vi,en}/learning.json` — Kiểm chứng: `locales.test.ts` đạt
- [x] T012 [P] Xây dựng client `web/src/modules/learning/api/learningPathApi.ts` dùng `learningApi` (`openapi-fetch`) — Kiểm chứng: `npm run typecheck` đạt
- [x] T013 Xây dựng thành phần `LearningPathTab.tsx` (`SCR-11` cho sinh viên xem/bắt đầu/tiếp tục bài lab và `SCR-22` cho giảng viên cấu hình lộ trình, xem tiến độ lớp) và tích hợp vào `ClassDetailPage.tsx` — Kiểm chứng: `npm test`, `npm run lint`, `npm run build` đạt

## Giai đoạn cuối: Hoàn thiện

- [x] T014 Cập nhật nhật ký AI `docs/08-nhat-ky-su-dung-ai.md` và chạy toàn bộ kiểm tra cục bộ (Gradle test, Vitest, typecheck, lint, build) — Kiểm chứng: toàn bộ test suite xanh
