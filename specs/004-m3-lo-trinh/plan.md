# Kế hoạch: Lộ trình luyện tập, điều kiện tiên quyết và bắt đầu bài qua content-api

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/004-m3-lo-trinh/spec.md` |
| Module | M3 (Học tập và kỳ thi) |
| Mốc | MA |
| Ngày lập | 22/11/2026 |
| Issue | #41 |

---

## 1. Tóm tắt

Hiện thực chức năng Lộ trình luyện tập (`L02`, `AC-L1.1`, `BR-M3.01`) cho Module M3 (`services/learning` và `web/src/modules/learning`). Bổ sung migration Flyway `V3__learning_paths_and_attempts.sql` tạo các bảng `published_labs`, `learning_paths`, `learning_path_items`, `learning_attempts`; mở rộng `services/learning/api/openapi.yaml` thêm các operation quản lý lộ trình và bắt đầu lượt làm bài luyện tập; tích hợp `AttemptsApi.createAttempt` và `LabsApi` của M2; lắng nghe các sự kiện `content.lab.published`, `content.attempt.step-checked`, `content.attempt.resumed`, `content.attempt.graded` từ RabbitMQ; và hoàn thiện giao diện tab Lộ trình trên `ClassDetailPage.tsx` (`SCR-11`, `SCR-22`).

---

## 2. Bối cảnh kỹ thuật

| Mục | Giá trị |
|---|---|
| Ngôn ngữ, phiên bản | Java 25 (hỗ trợ JDK 21); Spring Boot 4.1.1; TypeScript 5.9, React 19.3 |
| Thư viện chính | Spring Data JPA, Flyway, Spring AMQP (RabbitMQ), Spring HTTP Interface (`AttemptsApi`, `LabsApi` sinh từ `contracts/content-api.yaml`), `crucible-platform` (`InboxGuard`), `openapi-fetch` |
| Lưu trữ | PostgreSQL 18: bảng `published_labs`, `learning_paths`, `learning_path_items`, `learning_attempts` |
| Kiểm thử | JUnit 5, Mockito, MockMvc, HTTP stub server cho `content-api`, Vitest |
| Ràng buộc | Mọi tiêu chí `AC-L1.1`, `BR-M3.01` có kiểm thử mang mã; không có văn bản thô trong JSX (`locales.test.ts`); phản hồi lỗi theo RFC 9457 kèm `traceId` |

---

## 3. Kiểm tra theo hiến pháp

| Nguyên tắc | Đạt | Ghi chú |
|---|---|---|
| I. Yêu cầu dẫn từ tài liệu đã duyệt; không còn điểm chưa làm rõ | Có | Bám sát `L02`, `AC-L1.1`, `BR-M3.01` trong CR-DOC-01, CR-DOC-03 và CR-MOD-M3 |
| II. Hợp đồng: không đổi, hoặc thay đổi được tách thành pull request riêng | Có | Sử dụng đúng `contracts/content-api.yaml` và `contracts/events.asyncapi.yaml` đã merge |
| III. Mỗi `AC-*`, `BR-*` được hiện thực có kiểm thử mang mã | Có | Kiểm thử mang mã `AC_L1_1`, `BR_M3_01` trong `LearningPathServiceTest` và `LearningPathControllerTest` |
| IV. Chỉ sửa mã trong module; phụ thuộc module khác được ghi ở mục 7 | Có | Chỉ sửa mã trong M3 (`services/learning/`, `web/src/modules/learning/`, `web/src/locales/{vi,en}/learning.json`) |
| V. Bí mật, log, migration, metric theo quy định | Có | Thêm migration mới `V3__learning_paths_and_attempts.sql`, không sửa `V1`, `V2` |

---

## 4. Cấu trúc mã

```text
services/learning/
├── api/
│   └── openapi.yaml                                    # Bổ sung tag learning-paths và các operation lộ trình
└── src/
    ├── main/
    │   ├── java/dev/crucible/learning/
    │   │   ├── api/
    │   │   │   └── LearningPathController.java         # Hiện thực LearningPathsApi
    │   │   ├── application/
    │   │   │   ├── LearningPathService.java            # Quản lý lộ trình, kiểm tra BR-M3.01, gọi createAttempt
    │   │   │   └── ContentEventHandlerService.java     # Xử lý sự kiện content.lab.published, content.attempt.*
    │   │   ├── domain/
    │   │   │   ├── PublishedLabEntity.java
    │   │   │   ├── LearningPathEntity.java
    │   │   │   ├── LearningPathItemEntity.java
    │   │   │   ├── LearningAttemptEntity.java
    │   │   │   ├── AttemptContextType.java             # PRACTICE, ASSIGNMENT, EXAM
    │   │   │   └── LearningAttemptState.java           # ACTIVE, LOST, SUBMITTED, GRADED
    │   │   └── infrastructure/
    │   │       ├── messaging/
    │   │       │   └── ContentEventsListener.java      # RabbitMQ listener với InboxGuard
    │   │       └── persistence/
    │   │           ├── PublishedLabRepository.java
    │   │           ├── LearningPathRepository.java
    │   │           ├── LearningPathItemRepository.java
    │   │           └── LearningAttemptRepository.java
    │   └── resources/
    │       └── db/migration/
    │           └── V3__learning_paths_and_attempts.sql
    └── test/
        └── java/dev/crucible/learning/
            ├── api/
            │   └── LearningPathControllerTest.java
            └── application/
                ├── LearningPathServiceTest.java
                └── ContentEventHandlerServiceTest.java

web/src/
├── locales/
│   ├── vi/learning.json
│   └── en/learning.json
└── modules/learning/
    ├── api/
    │   └── learningPathApi.ts
    ├── components/
    │   └── LearningPathTab.tsx                         # Giao diện lộ trình cho SV (SCR-11) và GV/TG (SCR-22)
    └── pages/
        └── ClassDetailPage.tsx
```

---

## 5. Mô hình dữ liệu và Migration (`V3__learning_paths_and_attempts.sql`)

```sql
CREATE TABLE IF NOT EXISTS published_labs (
    version_id UUID PRIMARY KEY,
    lab_id UUID NOT NULL,
    version INT NOT NULL,
    slug VARCHAR(128) NOT NULL,
    title VARCHAR(255) NOT NULL,
    max_score NUMERIC(10, 2) NOT NULL DEFAULT 100,
    step_count INT NOT NULL DEFAULT 1,
    image VARCHAR(255) NOT NULL,
    profile VARCHAR(32) NOT NULL DEFAULT 'small',
    published_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_published_labs_lab_id ON published_labs (lab_id, version DESC);

CREATE TABLE IF NOT EXISTS learning_paths (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id UUID NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_learning_paths_class UNIQUE (class_id)
);

CREATE TABLE IF NOT EXISTS learning_path_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    path_id UUID NOT NULL REFERENCES learning_paths(id) ON DELETE CASCADE,
    lab_id UUID NOT NULL,
    item_order INT NOT NULL,
    min_score NUMERIC(10, 2) NOT NULL DEFAULT 0,
    prerequisite_item_id UUID REFERENCES learning_path_items(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_learning_path_items_path_order ON learning_path_items (path_id, item_order);

CREATE TABLE IF NOT EXISTS learning_attempts (
    attempt_id UUID PRIMARY KEY,
    session_id UUID,
    user_id UUID NOT NULL,
    class_id UUID NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    context_type VARCHAR(32) NOT NULL,
    context_ref VARCHAR(96) NOT NULL,
    context_id UUID NOT NULL,
    lab_id UUID NOT NULL,
    version_id UUID,
    attempt_number INT NOT NULL,
    state VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    effective_deadline TIMESTAMPTZ,
    submitted_at TIMESTAMPTZ,
    graded_at TIMESTAMPTZ,
    raw_score NUMERIC(10, 2),
    max_score NUMERIC(10, 2),
    late_days INT NOT NULL DEFAULT 0,
    final_score NUMERIC(10, 2),
    steps_passed INT NOT NULL DEFAULT 0,
    steps_total INT NOT NULL DEFAULT 0,
    last_step_checked_at TIMESTAMPTZ,
    auto_compensated_seconds INT NOT NULL DEFAULT 0,
    extra_time_minutes INT NOT NULL DEFAULT 0,
    lost_at TIMESTAMPTZ,
    cpu_alert_at TIMESTAMPTZ,
    cpu_ratio NUMERIC(6, 4),
    recording_available BOOLEAN NOT NULL DEFAULT FALSE,
    variant_values JSONB,
    CONSTRAINT uk_learning_attempts_number UNIQUE (context_type, context_id, user_id, attempt_number)
);

CREATE INDEX IF NOT EXISTS idx_attempts_active_deadline
    ON learning_attempts (context_type, state, effective_deadline)
    WHERE state IN ('ACTIVE', 'LOST');
CREATE INDEX IF NOT EXISTS idx_attempts_session ON learning_attempts (session_id);
CREATE INDEX IF NOT EXISTS idx_attempts_context_user ON learning_attempts (context_type, context_id, user_id);
```

---

## 6. Hợp đồng và phụ thuộc

| Hạng mục | Nội dung |
|---|---|
| API gọi sang M2 | `POST /v1/attempts` (`AttemptsApi.createAttempt`), `GET /v1/labs` (`LabsApi.listPublishedLabs`), `GET /v1/labs/{labId}` (`LabsApi.getLabSummary`) |
| Sự kiện nhận từ M2 | `content.lab.published`, `content.attempt.step-checked`, `content.attempt.resumed`, `content.attempt.graded` |
| Thay đổi hợp đồng | Không có |

---

## 7. Kiểm thử và kiểm chứng

| Mức | Nội dung kiểm thử | Mã tiêu chí |
|---|---|---|
| **Đơn vị & HTTP tích hợp** | `LearningPathServiceTest`: cấu hình lộ trình, kiểm tra điều kiện tiên quyết (`403 PREREQUISITE_NOT_MET`), người ngoài lớp (`403 FORBIDDEN`), gọi `createAttempt` sang M2, chuyển tiếp lỗi `402 QUOTA_EXHAUSTED` / `409 SESSION_LIMIT` | `AC-L1.1`, `BR-M3.01` |
| **Đơn vị sự kiện** | `ContentEventHandlerServiceTest`: xử lý `content.lab.published`, `content.attempt.step-checked`, `content.attempt.resumed`, `content.attempt.graded` và mở khóa bài kế tiếp | `AC-L1.1`, `L02` |
| **Controller** | `LearningPathControllerTest`: kiểm tra MockMvc cho `GET/PUT /v1/classes/{classId}/learning-paths` và `POST /v1/learning-path-items/{itemId}/attempts` (cả ca 2xx và 403) | `AC-L1.1`, `BR-M3.01` |
| **Giao diện** | Vitest (`locales.test.ts`) & TypeScript typecheck & Vite build cho `LearningPathTab.tsx` và `ClassDetailPage.tsx` | `SCR-11`, `SCR-22` |
