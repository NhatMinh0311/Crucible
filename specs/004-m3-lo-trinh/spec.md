# Đặc tả: Lộ trình luyện tập, điều kiện tiên quyết và bắt đầu bài qua content-api

| Thuộc tính | Giá trị |
|---|---|
| Mã | 004-m3-lo-trinh |
| Module | M3 (Học tập và kỳ thi) |
| Mốc | MA |
| Trạng thái | Đã duyệt |
| Ngày lập | 22/11/2026 |
| Issue | #41 |
| Tài liệu liên quan | CR-DOC-01 mục 5.3 (L02), mục 7.3 US-L1 (AC-L1.1); CR-DOC-03 mục 3.2, 3.4, 4.4; CR-DOC-10 UC03, UC12; CR-DOC-11 SCR-11, SCR-22; CR-MOD-M3 (BR-M3.01) |
| Yêu cầu ban đầu | "Lộ trình luyện tập, điều kiện tiên quyết, bắt đầu bài qua content-api (#41)" |

---

## 1. Mục tiêu

Cho phép giảng viên thiết lập chuỗi bài lab luyện tập theo thứ tự có điều kiện tiên quyết (bài sau mở khi bài trước đạt ngưỡng điểm quy định) và theo dõi tiến độ hoàn thành của cả lớp. Sinh viên trong lớp thấy rõ các bài lab đã mở và bị khóa trên lộ trình, bắt đầu làm bài không giới hạn số lượt thông qua `content-api` của M2, và tự động mở khóa bài kế tiếp ngay khi lượt làm bài đạt ngưỡng điểm.

---

## 2. Phạm vi

| Thuộc phạm vi | Ngoài phạm vi |
|---|---|
| Tạo và cập nhật lộ trình luyện tập của lớp học (`GET/PUT /v1/classes/{classId}/learning-paths`) | Bài tập có hạn nộp, số lượt tối đa và phạt nộp muộn (Issue #42) |
| Khai báo thứ tự bài lab, bài tiên quyết (`prerequisite_item_id`) và ngưỡng điểm (`min_score`) để mở bài kế tiếp | Thông báo trong ứng dụng và email (Issue #43, #44) |
| Kiểm tra ghi danh và điều kiện tiên quyết (`BR-M3.01`, trả `403 PREREQUISITE_NOT_MET`) trước khi gọi `createAttempt` của M2 (`POST /v1/learning-path-items/{itemId}/attempts`) | Kỳ thi, đặt trước tài nguyên và phòng chờ thi (Issue #45) |
| Đồng bộ siêu dữ liệu bài lab xuất bản (`content.lab.published`) và kết quả chấm điểm (`content.attempt.graded`, `content.attempt.step-checked`, `content.attempt.resumed`) từ M2 | Giao diện làm bài lab và terminal `SCR-12` (Module M2 phụ trách) |
| Giao diện lộ trình cho sinh viên (`SCR-11`) và cấu hình lộ trình + bảng tiến độ lớp cho giảng viên (`SCR-22`) | |

---

## 3. Câu chuyện người dùng

### US1 — Giảng viên thiết lập lộ trình luyện tập và điều kiện tiên quyết (Ưu tiên P1; US-L1, L02, UC12)

Là giảng viên phụ trách lớp, tôi muốn sắp xếp chuỗi bài lab luyện tập theo thứ tự và đặt ngưỡng điểm tối thiểu cần đạt ở bài trước để mở bài sau, nhằm dẫn dắt sinh viên học từ cơ bản tới nâng cao.

**Vì sao ưu tiên này**: Cần có lộ trình bài lab trong lớp trước khi sinh viên có thể bắt đầu luyện tập.

**Kiểm thử độc lập**: Giảng viên lưu lộ trình gồm 2 bài lab (Bài 1 ngưỡng 70 điểm mở Bài 2); truy vấn lại lộ trình thấy đúng thứ tự, ngưỡng điểm và quan hệ tiên quyết.

**Kịch bản chấp nhận**:
1. **Cho** giảng viên phụ trách lớp gửi danh sách các chặng bài lab theo thứ tự kèm ngưỡng điểm mở bài tiếp theo, **khi** gọi `PUT /v1/classes/{classId}/learning-paths`, **thì** hệ thống lưu lộ trình, thiết lập `prerequisite_item_id` cho từng chặng kế tiếp và bảo toàn mã chặng (`id`) cùng tiến độ của các bài lab giữ lại trong lộ trình.
2. **Cho** thành viên lớp không phải giảng viên phụ trách (sinh viên hoặc trợ giảng), **khi** gọi `PUT /v1/classes/{classId}/learning-paths`, **thì** hệ thống từ chối với lỗi `403 FORBIDDEN`; người ngoài lớp nhận `404 NOT_FOUND` với cùng thông điệp như lớp không tồn tại (`CR-DOC-03` mục 3.2).

---

### US2 — Sinh viên xem lộ trình và bắt đầu bài lab thỏa điều kiện tiên quyết (Ưu tiên P1; US-L1, AC-L1.1, BR-M3.01, UC03)

Là sinh viên của lớp, tôi muốn xem các bài lab trong lộ trình (bài nào đã mở, bài nào bị khóa, điểm cao nhất đã đạt) và bấm bắt đầu làm bài lab đã mở để hệ thống cấp môi trường thực hành qua M2.

**Vì sao ưu tiên này**: Hiện thực tiêu chí cốt lõi `AC-L1.1` và luồng luyện tập đầu cuối của mốc `MA`.

**Kiểm thử độc lập**: Sinh viên bắt đầu Bài 1 (không có tiên quyết) thành công; thử bắt đầu Bài 2 khi chưa đạt Bài 1 nhận `403 PREREQUISITE_NOT_MET`; sau khi Bài 1 có điểm đạt ngưỡng, bắt đầu Bài 2 thành công.

**Kịch bản chấp nhận**:
1. **Cho** sinh viên thuộc lớp và chặng bài lab không có bài tiên quyết (hoặc đã có lượt `GRADED` của bài tiên quyết đạt `final_score >= min_score`), **khi** gọi `POST /v1/learning-path-items/{itemId}/attempts`, **thì** M3 gọi `createAttempt` sang M2 với `context = {type: PRACTICE, ref: track:<itemId>}` và `quotaAccountRef = class:<classId>`, lưu bản ghi `learning_attempts` và trả về thông tin lượt làm bài.
2. **Cho** sinh viên thuộc lớp nhưng chưa có lượt `GRADED` nào của bài tiên quyết đạt ngưỡng `min_score`, **khi** gọi `POST /v1/learning-path-items/{itemId}/attempts`, **thì** hệ thống từ chối với lỗi `403 PREREQUISITE_NOT_MET` (`AC-L1.1`, `BR-M3.01`).
3. **Cho** người dùng không thuộc lớp, **khi** gọi `POST /v1/learning-path-items/{itemId}/attempts`, **thì** hệ thống từ chối với lỗi `404 NOT_FOUND` cùng thông điệp với chặng không tồn tại (`CR-DOC-03` mục 3.2); giảng viên hoặc trợ giảng của lớp gọi tạo lượt luyện tập của lớp nhận `403 FORBIDDEN` (`BR-M3.01`).

---

### US3 — Cập nhật điểm từ sự kiện M2 và theo dõi tiến độ lớp (Ưu tiên P2; L02, UC12, SCR-22)

Là giảng viên hoặc trợ giảng của lớp, tôi muốn xem bảng tiến độ hoàn thành các bài trong lộ trình của toàn bộ sinh viên trong lớp để biết sinh viên nào đang gặp khó khăn.

**Vì sao ưu tiên này**: Hoàn thiện yêu cầu theo dõi tiến độ lớp của chức năng `L02` trên màn hình `SCR-22`.

**Kiểm thử độc lập**: Khi M3 nhận sự kiện `content.attempt.graded` từ M2, điểm của lượt làm bài được cập nhật; truy vấn `GET /v1/classes/{classId}/learning-paths` trả về điểm cao nhất, số lượt và trạng thái mở khóa chính xác.

**Kịch bản chấp nhận**:
1. **Cho** lượt làm bài luyện tập đang ở trạng thái `ACTIVE`, **khi** M3 nhận sự kiện `content.attempt.graded` từ M2, **thì** hệ thống cập nhật `state = GRADED`, `raw_score`, `max_score`, `final_score` và `graded_at`; nếu điểm đạt ngưỡng `min_score`, chặng kế tiếp trên lộ trình tự động mở khóa cho sinh viên.
2. **Cho** giảng viên hoặc trợ giảng xem lộ trình của lớp trên `SCR-22`, **khi** gọi `GET /v1/classes/{classId}/learning-paths`, **thì** phản hồi bao gồm thống kê số sinh viên đã hoàn thành (đạt ngưỡng điểm) trên từng chặng bài lab.

---

## 4. Yêu cầu chi tiết

| Mã | Yêu cầu nghiệp vụ | Nguồn |
|---|---|---|
| **FR-001** | Mỗi lớp học có một lộ trình luyện tập gồm danh sách có thứ tự các bài lab (`learning_path_items`), mỗi chặng có ngưỡng điểm `min_score` (>= 0) và tham chiếu bài tiên quyết `prerequisite_item_id` (rỗng ở bài đầu tiên). | `L02`, `CR-MOD-M3 mục 3.1` |
| **FR-002** | Sinh viên chỉ bắt đầu được bài lab trong lộ trình khi là thành viên của lớp và đã có ít nhất một lượt `GRADED` của bài tiên quyết đạt `final_score >= min_score`; vi phạm tiên quyết trả `403 PREREQUISITE_NOT_MET`. | `AC-L1.1`, `BR-M3.01` |
| **FR-003** | Lộ trình luyện tập không giới hạn số lượt làm bài của sinh viên và không tính vào điểm tổng kết học phần. | `L02` |
| **FR-004** | Khi tạo lượt làm bài luyện tập, M3 gọi `createAttempt` của M2 với `context = {type: PRACTICE, ref: track:<itemId>}`, `quotaAccountRef = class:<classId>`, `hintsEnabled = true`, `checkFeedback = FULL`; nếu M2 trả lỗi (`402 QUOTA_EXHAUSTED`, `409 SESSION_LIMIT`, `409 LAB_NOT_PUBLISHED`), M3 chuyển tiếp nguyên mã lỗi RFC 9457 về giao diện. | `CR-DOC-03 mục 3.4, 4.4`, `BR-M3.01` |
| **FR-005** | M3 lắng nghe các sự kiện `content.lab.published`, `content.attempt.step-checked`, `content.attempt.resumed`, `content.attempt.graded` qua RabbitMQ với `InboxGuard` để đồng bộ danh mục bài lab và trạng thái/điểm số lượt làm bài. | `CR-MOD-M3 mục 6` |

### Thực thể chính

- **BaiLabXuatBan (`published_labs`)**: Bản sao siêu dữ liệu phiên bản bài lab đã xuất bản từ M2 (`lab_id`, `version_id`, `version`, `slug`, `title`, `max_score`, `step_count`, `image`, `profile`).
- **LoTrinhLuyenTap (`learning_paths`, `learning_path_items`)**: Chuỗi bài lab luyện tập của lớp học kèm thứ tự, bài tiên quyết và ngưỡng điểm mở bài tiếp theo.
- **LuotLamBai (`learning_attempts`)**: Bản ghi theo dõi lượt làm bài phía M3 liên kết với `attempt_id` của M2 và `session_id` của M1.

---

## 5. Tiêu chí thành công

| Mã | Tiêu chí | Cách đo |
|---|---|---|
| **SC-001** | 100% yêu cầu bắt đầu bài lab chưa đạt ngưỡng điểm tiên quyết bị chặn với đúng mã lỗi `403 PREREQUISITE_NOT_MET`. | Kiểm thử đơn vị và controller mang mã `AC_L1_1`, `BR_M3_01` |
| **SC-002** | Ngay sau khi nhận sự kiện `content.attempt.graded` đạt ngưỡng điểm của chặng trước, chặng kế tiếp chuyển sang trạng thái mở khóa (`unlocked = true`) và cho phép tạo lượt làm bài mới. | Kiểm thử tích hợp luồng sự kiện và bắt đầu bài kế tiếp |

---

## 6. Trường hợp biên

| Trường hợp | Xử lý |
|---|---|
| Lớp học chưa được giảng viên cấu hình lộ trình | `GET /v1/classes/{classId}/learning-paths` trả lộ trình rỗng (`items: []`), giao diện hiển thị trạng thái trống và nút tạo lộ trình cho giảng viên. |
| Sinh viên làm nhiều lượt trên cùng một bài trong lộ trình (lượt 1 đạt 80 điểm, lượt 2 đạt 40 điểm) | Điều kiện tiên quyết xét theo điểm cao nhất (`MAX(final_score)`) của các lượt `GRADED`, nên bài kế tiếp vẫn được giữ mở khóa. |
| M2 trả `402 QUOTA_EXHAUSTED` hoặc `409 SESSION_LIMIT` khi sinh viên bấm bắt đầu | M3 chuyển tiếp nguyên mã lỗi RFC 9457 kèm `traceId` để giao diện hiển thị thông báo đã bản địa hóa. |
| Sự kiện `content.attempt.graded` đến trùng lặp hoặc có `sequence` cũ hơn | `InboxGuard` loại trùng và bỏ qua sự kiện cũ theo quy ước tại CR-DOC-03 mục 5.2. |

---

## 7. Giả định và phụ thuộc

- **Module M2 (`content-service`)**: Cung cấp API `POST /v1/attempts` (`createAttempt`), `GET /v1/labs` (`listPublishedLabs`) và phát sự kiện `content.lab.published`, `content.attempt.graded`.
- **Module M3 (Issue #40)**: Sử dụng bảng `classes`, `class_members` và cơ chế phân quyền/xác thực đã xây dựng ở đặc tả `003-m3-lop-hoc`.
