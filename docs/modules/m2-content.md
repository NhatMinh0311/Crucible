# Thiết kế module M2 — Bài lab và chấm điểm

| Thuộc tính | Giá trị |
|---|---|
| Mã tài liệu | CR-MOD-M2 |
| Phiên bản | 0.1 |
| Ngày ban hành | 09/12/2026 |
| Người phụ trách | MinhBuiAnh (`@MinhBuiAnh`) |
| Tài liệu liên quan | CR-DOC-01 mục 5.2, 5.6, 7.2; CR-DOC-02; CR-DOC-03; CR-DOC-04; CR-DOC-05; CR-DOC-06; CR-DOC-10; CR-DOC-11; ADR-0001, ADR-0005, ADR-0010, ADR-0011, ADR-0012, ADR-0016 |

Thiết kế này mô tả phần bên trong M2. Hợp đồng với M1, M3 và lược đồ đặc tả bài lab được quy định tại
`contracts/` và CR-DOC-03; tài liệu này chỉ tham chiếu, không thay thế các hợp đồng đó.

## 1. Phạm vi và trách nhiệm

M2 (`content-service` và `web/src/modules/content`) sở hữu bài lab, phiên bản, biến thể, lượt làm bài, kiểm tra từng
bước và kết quả chấm. MVP gồm C01–C11, C13–C17 theo CR-DOC-01 mục 5.2:

- **Soạn và quản lý bài lab (C01–C04, C11):** form và YAML đồng bộ hai chiều; kiểm tra lược đồ và quy tắc ngữ nghĩa;
  xem trước biến thể; thư viện riêng tư/chia sẻ; nhân bản; phiên bản đã xuất bản bất biến.
- **Kiểm thử và chạy thử (C05, C13):** chạy thử bản nháp với seed do giảng viên chọn; kiểm thử trước khi xuất bản trên
  5 seed; ghi nhận kết quả từng seed, lỗi và mức dùng bộ nhớ.
- **Tham số hóa (C02, C03, C06):** sinh `pick`, `range`, `pattern`, `subnet`; thỏa `constraints.distinct`; chọn lỗi cài
  sẵn theo seed; mỗi lượt làm bài có biến thể ổn định, không tiết lộ biến thể của người khác.
- **Lượt làm bài và chấm (C07–C10, C14, C16, C17):** tạo, tiếp tục và nộp lượt; kiểm tra bước; lưu tiến độ và điểm;
  phục hồi môi trường; chấm câu trả lời, gợi ý, chấm cuối và phản hồi theo ngữ cảnh.
- **Chấm ngầm (C15):** định kỳ chấm tiến độ các lượt thi; kết quả không được lộ cho học viên ngoài chế độ `FULL`.

**Ngoài MVP:** C12 (bước phụ thuộc) là phạm vi mở rộng. Môi trường nhiều máy (R14), bài lab Docker (R15) và các phần mở
rộng khác tại CR-DOC-01/ADR không được triển khai trong tài liệu thiết kế MVP này.

M2 không quản lý lớp, ghi danh, điều kiện tiên quyết, lịch thi hoặc thời hạn nghiệp vụ của lớp; M3 kiểm tra các điều kiện
đó trước khi gọi Content API. M2 không đọc CSDL của M1 hoặc M3.

## 2. Thành phần triển khai

```mermaid
flowchart LR
    Browser["Trình duyệt"]
    Web["Giao diện M2<br/>React 19, TypeScript"]
    Api["content-service<br/>Spring Boot 4, Java 25"]
    App["application / domain"]
    Infra["infrastructure<br/>JPA, Flyway, REST, AMQP"]
    Db[("PostgreSQL<br/>content")]
    M1["M1 runtime-api"]
    M3["M3 learning-service"]
    Broker[["RabbitMQ<br/>crucible.events"]]
    IdP["Keycloak"]

    Browser --> Web --> Api
    Api --> App --> Infra
    Infra --> Db
    Infra --> M1
    Infra --> Broker
    M3 -->|"Content API"| Api
    Api --> IdP
```

| Thành phần | Công nghệ | Trách nhiệm | Số bản sao |
|---|---|---|---|
| `content-service` | Spring Boot 4.1.1, Java 25, Spring Data JPA, Flyway | API M2, quy tắc nghiệp vụ, tích hợp M1/M3, xử lý sự kiện, outbox/inbox và tác vụ định kỳ | 1 theo CR-DOC-02 |
| API của M2 | Controller sinh từ `contracts/content-api.yaml`; API riêng cho giao diện do M2 sở hữu | Cung cấp Content API cho M3 và các thao tác nội bộ phục vụ giao diện M2 | Trong `content-service` |
| Giao diện M2 | React 19, TypeScript strict, React Router, TanStack Query, i18next, Lucide | Thư viện, soạn bài, chạy thử, giao diện thao tác lượt làm bài | Đóng gói trong `web` |
| CSDL `content` | PostgreSQL 18 | Bài lab, phiên bản, lượt làm bài, kết quả, cấu hình và dữ liệu outbox/inbox | 1 |
| Hàng đợi sự kiện | RabbitMQ 4.3, exchange `crucible.events` | Phát sự kiện M2 qua outbox; nhận sự kiện phiên của M1 | Dùng chung nền tảng |
| Thư viện nền tảng | `libs/java/crucible-platform` | JWT/Keycloak, lỗi RFC 9457, truy vết, outbox/inbox | Nhúng trong dịch vụ |

API server dùng cấu hình sinh từ `contracts/content-api.yaml`; client gọi M1 được sinh từ
`contracts/runtime-api.yaml`. API chỉ phục vụ giao diện là phần nội bộ M2, không thêm vào hợp đồng M3.

## 3. Mô hình dữ liệu

```mermaid
erDiagram
    labs ||--o{ lab_versions : versions
    labs ||--o{ labs : cloned_from
    lab_versions ||--o{ attempts : pinned_version
    attempts ||--o{ attempt_steps : progress
    lab_versions ||--o{ lab_test_runs : tested
    lab_test_runs ||--o{ lab_test_seed_runs : seed_results
    settings ||--o{ settings_history : changes

    labs {
        uuid id PK
        uuid owner_user_id
        uuid source_lab_id FK
        varchar visibility
        timestamptz created_at
        timestamptz updated_at
    }
    lab_versions {
        uuid id PK
        uuid lab_id FK
        int version_number
        varchar state
        text source_yaml
        jsonb parsed_spec
        timestamptz created_at
        timestamptz published_at
    }
    attempts {
        uuid id PK
        uuid lab_id FK
        uuid version_id FK
        uuid user_id
        varchar context_type
        varchar context_ref
        int attempt_number
        varchar state
        uuid session_id
        jsonb variant_values
        jsonb selected_fault_ids
        jsonb grading_context
        numeric score
        numeric max_score
        timestamptz created_at
        timestamptz submitted_at
        timestamptz graded_at
    }
    attempt_steps {
        uuid attempt_id PK,FK
        varchar step_id PK
        varchar type
        boolean passed
        numeric points_awarded
        int hints_used
        int tries_used
        text final_answer
        timestamptz last_checked_at
    }
    lab_test_runs {
        uuid id PK
        uuid version_id FK
        uuid requested_by
        varchar kind
        varchar state
        timestamptz started_at
        timestamptz finished_at
    }
    lab_test_seed_runs {
        uuid id PK
        uuid run_id FK
        int seed_index
        varchar state
        bigint memory_peak_bytes
        boolean invalid_command
        jsonb step_results
    }
    settings {
        varchar key PK
        numeric value
        timestamptz updated_at
    }
    settings_history {
        uuid id PK
        varchar setting_key FK
        numeric old_value
        numeric new_value
        uuid changed_by
        timestamptz changed_at
    }
```

| Bảng | Khóa, ràng buộc và dữ liệu quan trọng |
|---|---|
| `labs` | UUID; chủ sở hữu là `owner_user_id`; `visibility` là riêng tư hoặc chia sẻ; `source_lab_id` ghi nguồn khi nhân bản. Không chứa dữ liệu lớp học. |
| `lab_versions` | UUID; duy nhất `(lab_id, version_number)`; một bản nháp đang hoạt động cho mỗi bài lab. `source_yaml` giữ nội dung YAML để hỗ trợ biên tập hai chiều; `parsed_spec` là biểu diễn đã kiểm tra để xử lý nghiệp vụ. Phiên bản đã xuất bản không cập nhật hoặc xóa. |
| `attempts` | UUID; tham chiếu cố định `lab_id` và `version_id`; lưu người làm, ngữ cảnh mờ do M3 cung cấp, số thứ tự lượt, session hiện tại, điểm và thông tin cần khôi phục. Biến thể và lỗi đã chọn được lưu để giữ nguyên kết quả khi tiếp tục; dữ liệu này chỉ được trả cho M3 với scope cho phép, không trả cho học viên. |
| `attempt_steps` | Khóa `(attempt_id, step_id)`; trạng thái/điểm của từng bước, số lần thử câu trả lời và gợi ý, câu trả lời cuối cần cho chấm cuối. Không lưu lời giải mẫu trong bản ghi lượt. |
| `lab_test_runs`, `lab_test_seed_runs` | Lưu người yêu cầu, loại chạy (chạy thử hoặc kiểm thử xuất bản), trạng thái và kết quả từng seed; lưu bộ nhớ đỉnh, `invalidCommand`, kết quả bước để giải thích việc xuất bản đạt/thất bại. |
| `settings`, `settings_history` | Bốn tham số M2 và lịch sử sửa; giá trị và thay đổi của tham số được ghi transactionally. |
| `outbox`, `inbox` | Bảng sự kiện do `crucible-platform` quản lý; ghi sự kiện cùng transaction nghiệp vụ, loại trùng khi nhận. |
| Bản ghi idempotency | Lưu khóa, hash yêu cầu và phản hồi trong 24 giờ theo CR-DOC-03 mục 3.3; cùng khóa khác nội dung trả `422 IDEMPOTENCY_KEY_REUSED`. |

Mỗi lượt tham chiếu phiên bản đã xuất bản cụ thể, không truy vấn “phiên bản mới nhất” khi tiếp tục hoặc chấm. Seed bí mật
không lưu hoặc trả cho người dùng. Khóa HMAC chỉ có trong cấu hình bí mật của dịch vụ; dữ liệu biến thể lưu ở mức cần
thiết để khôi phục và phân tích theo scope, không ghi vào log.

## 4. Quy tắc nghiệp vụ và máy trạng thái

### 4.1. Máy trạng thái

Phiên bản bài lab:

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> TESTING: yêu cầu xuất bản
    TESTING --> DRAFT: kiểm thử thất bại
    TESTING --> PUBLISHED: 5 seed đạt
    PUBLISHED --> [*]: bất biến
```

Sửa bài đã xuất bản tạo một bản ghi `lab_versions` mới ở trạng thái `DRAFT`; không chuyển trạng thái hay sửa nội dung
của bản ghi `PUBLISHED`.

Lượt làm bài:

```mermaid
stateDiagram-v2
    [*] --> ENV_PENDING: M3 tạo lượt, M2 yêu cầu phiên
    ENV_PENDING --> IN_PROGRESS: runtime.session.ready
    ENV_PENDING --> RESTORING: phiên mới khi tiếp tục
    RESTORING --> IN_PROGRESS: khôi phục bước đã đạt xong
    ENV_PENDING --> ENV_FAILED: runtime.session.failed
    IN_PROGRESS --> ENV_LOST: runtime.session.lost
    IN_PROGRESS --> SUSPENDED: phiên kết thúc trước khi nộp
    ENV_LOST --> ENV_PENDING: tiếp tục bằng phiên mới
    ENV_FAILED --> ENV_PENDING: thử lại bằng phiên mới
    SUSPENDED --> ENV_PENDING: tiếp tục bằng phiên mới
    IN_PROGRESS --> GRADING: nộp bài hoặc hết giờ
    GRADING --> GRADED: chấm cuối hoàn tất
    GRADED --> [*]
```

Các trạng thái và sự kiện phiên phải tương thích với `contracts/content-api.yaml`, `contracts/events.asyncapi.yaml` và
CR-DOC-02 mục 7.2.

### 4.2. Quy tắc

| Mã | Quy tắc | Tiêu chí liên quan |
|---|---|---|
| BR-M2.1 | Chỉ tác giả sửa bài gốc; bài riêng tư không hiển thị với giảng viên khác. Bài chia sẻ có thể được giao hoặc nhân bản; bản nhân bản là bài mới thuộc người nhân bản và lưu nguồn gốc. | AC-C1.7 |
| BR-M2.2 | Nội dung một phiên bản đã xuất bản là bất biến. Mọi chỉnh sửa tạo bản nháp phiên bản kế tiếp; lượt đang chạy và kỳ thi đã cố định tiếp tục dùng phiên bản cũ. | AC-C1.3, AC-C1.4 |
| BR-M2.3 | Khi nhập hoặc lưu đặc tả, kiểm tra JSON Schema và quy tắc ngữ nghĩa của `contracts/lab-spec/validate.py`; trả lỗi theo đường dẫn để giao diện chỉ ra trường sai. Chuyển form/YAML không được làm mất nội dung chưa sửa. | AC-C1.1, AC-C1.5 |
| BR-M2.4 | Chỉ xuất bản sau khi kiểm thử trên 5 seed khác nhau, mỗi seed dùng một phiên ưu tiên `LAB_CI`, đạt: trạng thái mới dựng khớp `expectInitially` (bỏ qua `any` và bước `answer`), lời giải mẫu đạt mọi bước `check`, không có `OUT_OF_MEMORY`, `ENVIRONMENT_FAILED` hoặc `invalidCommand`. | AC-C1.2, AC-C1.8 |
| BR-M2.5 | Nếu bộ nhớ đỉnh vượt `publish.memoryWarningRatio` (mặc định 0,8) giới hạn của profile, vẫn cho xuất bản khi các điều kiện bắt buộc đạt nhưng trả cảnh báo và đề xuất profile phù hợp. Bị OOM thì không xuất bản. | AC-C1.8 |
| BR-M2.6 | Sinh biến thể theo HMAC-SHA256 và thuật toán/ràng buộc tại CR-DOC-03 mục 4.4. Khóa HMAC không rời M2; không thể suy ra seed/biến thể người khác từ API của học viên. Không sinh được ràng buộc `distinct` sau 100 lần thì trả `422 VARIANT_UNSATISFIABLE`. | AC-C2.1, AC-C2.2 |
| BR-M2.7 | Một lượt luôn ghim `versionId` và giữ nguyên biến thể khi tiếp tục; lượt mới tăng số thứ tự và sinh biến thể mới. Với kỳ thi, thao tác tạo lặp lại cho cùng học viên/kỳ thi/bài lab trả về lượt hiện có. | AC-C1.4, AC-C2.1 |
| BR-M2.8 | Chấm bước `check` bằng exec từ M1 với `purpose=CHECK`; kiểm tra dùng bộ công cụ chỉ đọc, môi trường biến sạch và kết quả không phụ thuộc công cụ học viên sửa trong container. Không chạy đồng thời nhiều kiểm tra của cùng lượt. | AC-C2.3, AC-C2.4 |
| BR-M2.9 | Gợi ý được mở theo thứ tự khai báo; điểm tối đa sau gợi ý bằng `points × max(0, 1 − tổng penalty đã mở)`. Không trừ quá tổng điểm bước; tắt gợi ý theo `hintsEnabled` của ngữ cảnh thi. | AC-C2.6 |
| BR-M2.10 | Với `FULL`, trả đúng/sai và áp dụng giới hạn `maxTries`; điểm của câu trả lời là điểm lần trả lời cao nhất. Chuẩn hóa khoảng trắng đầu/cuối và hoa thường theo `caseSensitive`. Với `RECORDED_ONLY`/`DISABLED`, chỉ báo đã ghi nhận; chấm cuối dùng câu trả lời cuối cùng. | AC-C2.9–AC-C2.12 |
| BR-M2.11 | Bước trắc nghiệm xáo trộn phương án bằng thuật toán ở CR-DOC-03 mục 4.6. Đáp án có thể lấy từ lỗi đã chọn; chấm nhiều lựa chọn theo công thức hợp đồng và điểm không âm. | AC-C2.12 |
| BR-M2.12 | Với `answerFirst`, từ chối kiểm tra bước `check` cho tới khi bước trả lời đã được gửi; chấm ngầm và chấm cuối vẫn chấm mọi bước. | AC-C2.13 |
| BR-M2.13 | Khi tiếp tục, giữ điểm/bước đã đạt và chạy lời giải mẫu tương ứng trong phiên mới với `purpose=RESTORE` trước khi trả trạng thái `IN_PROGRESS`. Lỗi khôi phục được báo; không xóa điểm đã đạt và không đưa nội dung lời giải vào terminal học viên. | AC-C2.5, AC-C2.7, AC-C2.8 |
| BR-M2.14 | Chấm cuối chạy lại mọi lệnh kiểm tra trên trạng thái môi trường lúc nộp; bước trả lời dùng câu trả lời đúng hoặc câu trả lời cuối cùng đã ghi theo CR-DOC-03 mục 4.6. Điểm cuối được phát khi trạng thái chuyển `GRADED`. | AC-C2.5, AC-C2.11 |
| BR-M2.15 | Chấm ngầm kỳ thi theo `grading.backgroundIntervalMinutes` (mặc định 2 phút); trong `RECORDED_ONLY` và `DISABLED`, kết quả chấm ngầm không được trả cho học viên. | C15, AC-C2.11 |
| BR-M2.16 | Chỉ `environment.capabilities` được khai báo trong đặc tả đã kiểm tra mới chuyển cho M1. Hiện chỉ `NET_ADMIN` hợp lệ; không khai báo thì không yêu cầu capability bổ sung. | AC-C1.9 |
| BR-M2.17 | Mọi quyền sở hữu lượt làm bài được kiểm tra theo chủ lượt; đọc biến thể yêu cầu scope `content.variants.read`. Quyền lớp/tiên quyết do M3 quyết định, không suy ra bằng truy vấn CSDL M3. | CR-DOC-03 mục 3.2 |

## 5. API cho giao diện

Các operation dưới đây chỉ phục vụ giao diện M2; đây là trách nhiệm API nội bộ của module, không phải hợp đồng cho M3.
Đặc tả đầy đủ sẽ được duy trì riêng tại `services/content/api/openapi.yaml` theo cấu trúc tại mẫu module. API ngoài module
được định nghĩa duy nhất tại `contracts/content-api.yaml`.

| Operation nội bộ | Vai trò | Mục đích |
|---|---|---|
| `GET /v1/editor/labs` | `INSTRUCTOR` | Danh sách bài của tôi và bài được chia sẻ; lọc theo từ khóa, thẻ, ngôn ngữ và phân trang. |
| `POST /v1/editor/labs` | `INSTRUCTOR` | Tạo bài lab và bản nháp đầu tiên. |
| `GET /v1/editor/labs/{labId}` | `INSTRUCTOR` | Đọc metadata, quyền sở hữu và phiên bản hiện hành. |
| `PUT /v1/editor/labs/{labId}/draft` | Tác giả `INSTRUCTOR` | Lưu đặc tả YAML/form vào bản nháp; bản đã xuất bản không nhận cập nhật. |
| `POST /v1/editor/labs/{labId}/validate` | Tác giả `INSTRUCTOR` | Kiểm tra schema/ngữ nghĩa; trả lỗi gắn với đường dẫn trường. |
| `POST /v1/editor/labs/{labId}/preview` | Tác giả `INSTRUCTOR` | Kết xuất mô tả theo seed được chọn, không tạo lượt làm bài; có thể yêu cầu phiên để chạy thử terminal/check/solution. |
| `POST /v1/editor/labs/{labId}/publish-tests` | Tác giả `INSTRUCTOR` | Bắt đầu kiểm thử bản nháp trên 5 seed; trả định danh lượt kiểm thử để giao diện theo dõi. |
| `GET /v1/editor/publish-tests/{runId}` | Tác giả `INSTRUCTOR` | Đọc trạng thái, kết quả từng seed, bộ nhớ đỉnh, lỗi và cảnh báo. |
| `POST /v1/editor/labs/{labId}/publish` | Tác giả `INSTRUCTOR` | Xuất bản phiên bản sau khi lượt kiểm thử đạt; phát sự kiện `content.lab.published`. |
| `POST /v1/editor/labs/{labId}/clone` | `INSTRUCTOR` | Nhân bản bài chia sẻ thành bài riêng thuộc người gọi, ghi nguồn. |
| `POST /v1/attempts/{attemptId}/steps/{stepId}/check` | Chủ lượt `STUDENT` | Kiểm tra bước `check`; áp dụng phản hồi `FULL`, `RECORDED_ONLY` hoặc từ chối `DISABLED`. |
| `POST /v1/attempts/{attemptId}/steps/{stepId}/answer` | Chủ lượt `STUDENT` | Ghi câu trả lời; phản hồi theo chế độ của lượt. |
| `POST /v1/attempts/{attemptId}/steps/{stepId}/hints/{hintIndex}` | Chủ lượt `STUDENT` | Mở gợi ý tiếp theo, ghi nhận số lần dùng và điểm bị trừ. |

Các thao tác đọc lượt, nộp, tiếp tục và settings đã được định nghĩa trong Content API công bố, không lặp thành API nội
bộ: `GET /v1/attempts/{attemptId}`, `POST /v1/attempts/{attemptId}/submit`,
`POST /v1/attempts/{attemptId}/resume`, cùng `/v1/settings` và lịch sử. M3 gọi `POST /v1/attempts` với
`content.attempts.write`; M2 sinh biến thể, kết xuất môi trường và gọi M1. API nội bộ dùng OIDC, RFC 9457,
`traceparent` và kiểm tra quyền sở hữu; operation tạo/lặp lại an toàn tuân theo CR-DOC-03.

## 6. Sự kiện

Sự kiện theo CloudEvents 1.0 và lược đồ trong `contracts/events.asyncapi.yaml`. Mọi thay đổi nghiệp vụ cùng sự kiện tương
ứng được ghi vào `outbox` trong một transaction. Consumer ghi `id` vào `inbox`, xử lý idempotent và theo `sequence`;
retry/DLQ theo CR-DOC-03 mục 5.2.

| Sự kiện | Phát / nhận | Xử lý |
|---|---|---|
| `runtime.session.ready` | Nhận từ M1 | Dùng `labels.attemptId` liên kết phiên; chuyển lượt mới sang `IN_PROGRESS`, hoặc sang `RESTORING`/tiếp tục phục hồi nếu là phiên resume. |
| `runtime.session.expiring` | Nhận từ M1 | Cập nhật trạng thái/hiển thị thời hạn phiên cho lượt; không tự gia hạn phiên. |
| `runtime.session.failed` | Nhận từ M1 | Đưa lượt đang chờ về `ENV_FAILED`; cho phép tiếp tục theo quy tắc trạng thái. |
| `runtime.session.lost` | Nhận từ M1 | Đưa lượt đang chạy về `ENV_LOST`, giữ điểm và tiến độ. |
| `runtime.session.terminated` | Nhận từ M1 | Đồng bộ trạng thái phiên; lượt chưa nộp chuyển `SUSPENDED` theo nguyên nhân và ngữ cảnh. |
| `content.lab.published` | Phát M2; M1, M3 nhận | Thông báo phiên bản mới và thông tin môi trường để M1 kéo sẵn image, M3 cập nhật danh mục bài lab. |
| `content.attempt.step-checked` | Phát M2; M3 nhận | Báo tiến độ/điểm bước để M3 cập nhật tiến độ lớp và giám sát. |
| `content.attempt.resumed` | Phát M2; M3 nhận | Báo lượt đã tiếp tục bằng phiên mới để M3 xử lý tiến độ/bù giờ thi. |
| `content.attempt.graded` | Phát M2; M3 nhận | Báo điểm cuối hoặc điểm đã điều chỉnh để cập nhật bảng điểm. |

M2 không nhận `learning.exam.closed`; theo AsyncAPI, M1 là consumer của sự kiện này. Mã người dùng và mã tham chiếu của
M3 không được M2 diễn giải ngoài các trường được quy định trong hợp đồng.

## 7. Giao diện

| Màn hình/thành phần | Vai trò | Luồng chính |
|---|---|---|
| SCR-23 — Thư viện bài lab | Giảng viên | Xem bài của mình và bài chia sẻ, lọc, mở bài, tạo bài mới hoặc nhân bản. |
| SCR-24 — Soạn bài lab | Giảng viên | Chỉnh theo form hoặc YAML, xem trước với biến thể, kiểm tra lỗi và lưu bản nháp. |
| SCR-25 — Chạy thử/xuất bản | Giảng viên | Chọn seed, mở terminal thử, chạy check/solution; chạy 5 seed trước xuất bản và xem kết quả/bộ nhớ. |
| SCR-12 — Trang làm bài (phần M2) | Học viên | Hiển thị nội dung bài theo `metadata.language`, bước, gợi ý, câu trả lời và điểm; terminal thuộc M1. |
| SCR-14 — Kết quả từng bước (dữ liệu M2) | Học viên | M3 sở hữu màn hình; M2 cung cấp kết quả bước, điểm và trạng thái chấm theo API. |

SCR-23/24/25 và SCR-12 phải tuân theo CR-DOC-11, `DESIGN.md` và token theme. Màn hình soạn bài, chạy thử và làm bài
yêu cầu desktop từ 1024 px. Văn bản khung giao diện đi qua namespace dịch `content` đủ tiếng Việt/Anh; nội dung bài lab
hiển thị nguyên văn theo `metadata.language`, không tự dịch. Thời gian lưu UTC và hiển thị `Asia/Ho_Chi_Minh` qua
`useFormat()`. Vai trò `INSTRUCTOR` và `STUDENT` được kiểm soát ở giao diện và xác thực lại ở API.

## 8. Tác vụ định kỳ

| Tác vụ | Chu kỳ | Nội dung | Khóa phân tán |
|---|---|---|---|
| Chấm ngầm lượt thi | `grading.backgroundIntervalMinutes`, mặc định 2 phút (1–10) | Chấm các lượt thi đang hoạt động để ghi tiến độ phục vụ phục hồi/giám sát; không tiết lộ kết quả ngoài `FULL`. | Có, nếu chạy nhiều bản; ShedLock hoặc cơ chế tương đương |
| Chuyển tiếp outbox | Liên tục/định kỳ theo `crucible-platform` | Gửi CloudEvents chưa xác nhận lên RabbitMQ; đánh dấu sau publisher confirm. | Khóa/lease do thư viện nền tảng quản lý |
| Dọn dữ liệu outbox/inbox đã hết hạn | Hàng ngày hoặc theo chính sách thư viện | Xóa dòng đã gửi/đã xử lý sau thời hạn 7 ngày theo CR-DOC-03. | Theo cơ chế thư viện nền tảng |

Kiểm thử xuất bản và chấm cuối là tác vụ được yêu cầu theo API/sự kiện, không phải cron. Với một bản triển khai như kiến
trúc MVP, tác vụ vẫn phải idempotent để chịu được khởi động lại và gửi lại thông điệp.

## 9. Kiểm thử

| Mức | Công cụ/phương thức | Phạm vi |
|---|---|---|
| Unit | JUnit 5, AssertJ; mock client M1 khi kiểm tra logic thuần | Sinh biến thể/HMAC, ràng buộc, kết xuất, chấm điểm, máy trạng thái, phân quyền và tham số. |
| Tích hợp | Spring Boot Test, Testcontainers PostgreSQL/RabbitMQ | Migration, transaction, outbox/inbox, idempotency, truy vấn, xử lý lặp và consumer sự kiện. |
| Tích hợp với M1 | Runtime API trên máy phát triển theo CR-DOC-03 mục 2.3 | Tạo phiên, exec check/restore, kiểm thử 5 seed, phục hồi và đọc `resourceUsage`. |
| Hợp đồng nhà cung cấp | OpenAPI/Content API và bộ kiểm thử CI (Schemathesis); AsyncAPI lint/validate | Mọi phản hồi/operation đúng `contracts/content-api.yaml`; sự kiện phát đúng schema. |
| Giao diện | Vitest, Testing Library, kiểm tra TypeScript/lint | SCR-23/24/25, đồng bộ form/YAML, lỗi trường, quyền, trạng thái và dịch hai ngôn ngữ. |
| Đầu cuối | Kịch bản trên môi trường triển khai chuẩn | Soạn → kiểm thử → xuất bản → bắt đầu lượt → kiểm tra/tiếp tục/nộp → nhận điểm. |

Mọi tiêu chí và quy tắc được hiện thực phải có kiểm thử tự động mang mã `AC-*` hoặc `BR-M2.*` trong tên hoặc chú thích.
Theo CR-DOC-06 mục 6, một chức năng M2 chỉ được xem là hoàn thành khi kiểm thử tiêu chí đạt, kiểm thử hợp đồng và schema
sự kiện đạt, chức năng chạy trên môi trường chuẩn qua script triển khai, có metric/log chẩn đoán và tài liệu module cập
nhật. Các kiểm tra tiêu chí chính:

| Mã | Truy vết tới kiểm thử |
|---|---|
| AC-C1.1, AC-C1.5 | Schema/ngữ nghĩa trả đúng vị trí lỗi; chỉnh form/YAML rồi đổi tab không làm đổi nội dung ngoài trường sửa. |
| AC-C1.2, AC-C1.8 | Xuất bản với 5 seed; baseline, lời giải, OOM, `invalidCommand`, `ENVIRONMENT_FAILED`, cảnh báo bộ nhớ và đề xuất profile. |
| AC-C1.3, AC-C1.4 | Phiên bản published không sửa được; lượt hiện hữu vẫn ghim phiên bản cũ sau publish bản mới. |
| AC-C1.6 | Preview theo seed không tạo attempt. |
| AC-C1.7 | Quyền riêng tư, chia sẻ, nhân bản và nguồn gốc. |
| AC-C1.9 | Chuyển `NET_ADMIN` đúng cách; từ chối capability khác; bài không khai báo không nhận capability. |
| AC-C2.1, AC-C2.2 | Biến thể ổn định khi resume, thay đổi theo lượt mới, phân biệt học viên khi miền cho phép; không trả seed/biến thể trái scope. |
| AC-C2.3 | Đo p95 thao tác kiểm tra một bước không vượt 3 giây theo cách đo của yêu cầu. |
| AC-C2.4 | Thay công cụ trong container không làm đổi kết quả check. |
| AC-C2.5, AC-C2.10–AC-C2.13 | Giữ điểm luyện tập; chấm cuối thi; gợi ý, phản hồi, số lần thử, trắc nghiệm và `answerFirst`. |
| AC-C2.7, AC-C2.8 | Resume sau `LOST`/hết hạn/dừng; khôi phục điểm đã đạt trước khi giao terminal; lỗi restore không làm mất điểm/tiết lộ solution. |
| C15 | Tác vụ chấm ngầm theo chu kỳ; ẩn điểm trong `RECORDED_ONLY`/`DISABLED`. |

## 10. Quan sát

| Tín hiệu | Nội dung |
|---|---|
| Metric HTTP | Tốc độ yêu cầu, tỉ lệ lỗi 4xx/5xx và độ trễ theo operation; không gắn nhãn UUID, user ID, lab ID hay attempt ID. |
| Metric chấm | Thời lượng lệnh check, số lần check theo kết quả, thời lượng chấm cuối và độ trễ từ submit đến `GRADED`; đối chiếu SLO p95 ≤ 3 giây cho check. |
| Metric bài lab | Tổng lượt kiểm thử xuất bản theo trạng thái; seed thất bại theo mã lỗi ít chiều; số cảnh báo bộ nhớ và số lần `invalidCommand`. |
| Metric lượt làm bài | Gauge số lượt theo trạng thái và ngữ cảnh; số lần resume/restore thất bại; chấm ngầm thành công/thất bại. |
| Metric sự kiện | `crucible_outbox_lag_seconds{service="content"}`, sự kiện vào dead-letter và số lượng consumer lỗi theo metric vận hành CR-DOC-04 mục 7.2. |
| Log | JSON có `trace_id`/`traceparent`, operation, mã đối tượng cần chẩn đoán, trạng thái và mã lỗi; không ghi token, khóa HMAC, seed, lời giải, câu trả lời hoặc nội dung terminal. |
| Dashboard | Tốc độ/lỗi/độ trễ API M2; hàng đợi chấm; kết quả publish tests; độ trễ và lỗi outbox/consumer; phân bố trạng thái attempt. |

Metric triển khai qua Spring Actuator/Prometheus. Tên và nhãn metric M2 phải được chốt trong cấu hình quan sát, giữ cardinality
thấp và không thay thế các metric vận hành dùng chung trong CR-DOC-04 mục 7.2.

## 11. Cấu hình

### 11.1. Tham số hệ thống M2

Các giá trị có thể thay qua API settings chỉ dành cho `ADMIN`; cache làm mới không quá 60 giây. Giá trị áp dụng cho thao
tác mới, không hồi tố lên lượt hoặc phiên bản đã tạo.

| Khóa | Ý nghĩa | Mặc định |
|---|---|---|
| `grading.backgroundIntervalMinutes` | Chu kỳ chấm ngầm lượt thi, phút; hợp lệ 1–10 | 2 |
| `publish.memoryWarningRatio` | Ngưỡng cảnh báo bộ nhớ đỉnh so với giới hạn profile; hợp lệ 0,5–0,95 | 0,8 |
| `answer.defaultMaxTries` | Số lần trả lời mặc định của bước tự luận; hợp lệ 1–10 | 3 |
| `choice.defaultMaxTries` | Số lần chọn mặc định của bước trắc nghiệm; hợp lệ 1–10 | 1 |

### 11.2. Cấu hình triển khai

Các biến triển khai mặc định tại `services/content/src/main/resources/application.yaml`; không đưa bí mật vào kho mã hoặc
API settings.

| Biến | Ý nghĩa | Mặc định |
|---|---|---|
| `PORT` | Cổng HTTP của dịch vụ | `8082` |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Kết nối CSDL riêng `content` | URL localhost và tài khoản phát triển theo `application.yaml` |
| `AMQP_HOST`, `AMQP_PORT`, `AMQP_USER`, `AMQP_PASSWORD` | Kết nối RabbitMQ | localhost và thông tin phát triển |
| `OIDC_ISSUER`, `OIDC_CLIENT_SECRET` | Keycloak issuer và client credential của `content-service` | Issuer phát triển; secret lấy từ môi trường |
| `RUNTIME_API_URL` | Địa chỉ M1 runtime-api | `http://localhost:8081` |
| Khóa HMAC biến thể | Bí mật dùng để tạo seed HMAC; tên biến cụ thể do cấu hình triển khai chốt | Không có giá trị mặc định; bắt buộc cấp bí mật an toàn |

## Lịch sử thay đổi

| Phiên bản | Ngày | Nội dung |
|---|---|---|
| 0.1 | 09/12/2026 | Thiết kế ban đầu theo CR-DOC-01, CR-DOC-02, CR-DOC-03, CR-DOC-06 và mẫu module |
