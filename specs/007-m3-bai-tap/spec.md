# Đặc tả: Bài tập có thời hạn, chính sách nộp muộn, gia hạn riêng và cảnh báo tải cao điểm

| Thuộc tính | Giá trị |
|---|---|
| Mã | 007-m3-bai-tap |
| Module | M3 (Học tập và kỳ thi) |
| Mốc | MB |
| Trạng thái | Đã duyệt |
| Ngày lập | 08/12/2026 |
| Issue | #42 |
| Tài liệu liên quan | CR-DOC-01 mục 5.3 (L03), mục 7.3 US-L1 (AC-L1.2, AC-L1.3, AC-L1.4, AC-L1.6); CR-DOC-03 mục 3.2, 3.4, 4.4; CR-DOC-10 UC13; CR-DOC-11 SCR-11, SCR-22; CR-MOD-M3 mục 3.1, 3.2, 4.3 (BR-M3.02–BR-M3.04, BR-M3.06), mục 5, 8, 9.2 |
| Yêu cầu ban đầu | "Bài tập có thời hạn, chính sách nộp muộn, gia hạn riêng, cảnh báo tải cao điểm (#42)" |

---

## 1. Mục tiêu

Cho phép giảng viên giao bài lab làm bài tập có thời hạn nộp, giới hạn số lượt làm, chính sách quá hạn (không nhận hoặc nhận muộn có trừ điểm theo ngày) và cấp gia hạn riêng cho từng sinh viên kèm lý do. Khi giao bài tập hoặc đổi hạn nộp, hệ thống ước tính tải cao điểm trong 3 giờ trước hạn nộp và cảnh báo mềm nếu vượt sức chứa khả dụng hoặc vượt số phiên đồng thời của lớp. Sinh viên bắt đầu làm bài tập qua `content-api` trong giới hạn lượt và thời hạn, nhận điểm cao nhất sau khi trừ điểm nộp muộn, và các lượt quá hạn cuối cùng được tự động nộp qua tác vụ định kỳ.

---

## 2. Phạm vi

| Thuộc phạm vi | Ngoài phạm vi |
|---|---|
| Giao bài tập mới và sửa bài tập của lớp (`GET/POST /v1/classes/{classId}/assignments`, `PATCH /v1/assignments/{assignmentId}`) kèm ước tính tải cao điểm 3 giờ trước hạn nộp (`BR-M3.06`, `AC-L1.6`) | Gửi thông báo trong ứng dụng và email khi giao bài tập / gia hạn / nhắc hạn 24 giờ (Issue #43, #44) |
| Cấp gia hạn riêng cho từng sinh viên kèm lý do bắt buộc (`POST /v1/assignments/{assignmentId}/extensions`, `L03`) | Bảng điểm tổng hợp và xuất CSV của cả lớp (Issue #48) |
| Sinh viên tạo lượt làm bài tập (`POST /v1/assignments/{assignmentId}/attempts`) với kiểm tra hạn nộp (`409 ASSIGNMENT_CLOSED`), khóa đồng thời chống vượt số lượt (`409 ATTEMPT_LIMIT`) (`BR-M3.02`, `BR-M3.03`, `AC-L1.2`, `AC-L1.3`) | Kỳ thi đồng loạt, đặt trước tài nguyên và phòng chờ thi (Issue #45) |
| Tính số ngày nộp muộn `late_days`, điểm `final_score` khi nhận sự kiện `content.attempt.graded` và điểm bài tập bằng `MAX(final_score)` (`BR-M3.04`, `AC-L1.4`) | Giao diện làm bài lab và terminal `SCR-12` (Module M2) |
| Tác vụ định kỳ `AutoSubmitAssignmentsTask` (dùng khóa phân tán ShedLock) tự động gọi `submitAttempt` sang M2 cho các lượt `ASSIGNMENT` đã chạm `effective_deadline` (`AC-L1.2`) | |
| Giao diện bài tập trong trang chi tiết lớp học: tab Bài tập cho sinh viên (`SCR-11`) và quản lý bài tập, gia hạn riêng, hộp cảnh báo tải cao điểm cho giảng viên/trợ giảng (`SCR-22`) | |

---

## 3. Câu chuyện người dùng

### US1 — Giảng viên giao bài tập, đổi hạn nộp và nhận cảnh báo tải cao điểm (Ưu tiên P1; US-L1, L03, UC13, AC-L1.6, BR-M3.06)

Là giảng viên phụ trách lớp, tôi muốn giao bài lab làm bài tập có hạn nộp, số lượt tối đa và chính sách nộp muộn, đồng thời nhận cảnh báo kèm số liệu nếu khung 3 giờ trước hạn nộp có nguy cơ vượt sức chứa máy phiên hoặc vượt giới hạn phiên đồng thời của lớp, để chủ động điều chỉnh hạn nộp hoặc xác nhận lưu.

**Vì sao ưu tiên này**: Phải có bài tập được giao trước khi sinh viên có thể bắt đầu làm bài và hệ thống chấm điểm.

**Kiểm thử độc lập**: Giảng viên tạo bài tập với hạn nộp trong khung cao điểm vượt `availableSlots` của M1 hoặc `max_concurrent_sessions` của lớp -> nhận cảnh báo kèm số liệu, bài tập chưa lưu; gửi lại kèm cờ xác nhận -> bài tập được lưu thành công.

**Kịch bản chấp nhận**:
1. **Cho** giảng viên phụ trách lớp gửi yêu cầu tạo hoặc đổi hạn nộp bài tập khi số phiên ước tính trong 3 giờ trước hạn nộp không vượt sức chứa còn trống và không vượt `max_concurrent_sessions` của lớp, **khi** gọi `POST /v1/classes/{classId}/assignments` hoặc `PATCH /v1/assignments/{assignmentId}`, **thì** bài tập được lưu ngay và trả về đầy đủ thông tin bài tập.
2. **Cho** số phiên ước tính trong 3 giờ trước hạn nộp vượt `availableSlots` còn trống của M1 hoặc vượt `max_concurrent_sessions` của lớp và yêu cầu chưa bật cờ xác nhận, **khi** gọi `POST /v1/classes/{classId}/assignments` hoặc `PATCH /v1/assignments/{assignmentId}`, **thì** bài tập chưa được lưu và hệ thống trả về cảnh báo kèm số liệu (`estimatedSessions`, `availableSlots`, `overlappingAssignmentSessions`, `classMaxConcurrentSessions`, khung giờ cao điểm) (`AC-L1.6`, `BR-M3.06`).
3. **Cho** giảng viên gửi lại yêu cầu kèm cờ xác nhận lưu bất chấp cảnh báo tải, **khi** gọi API, **thì** bài tập được lưu thành công (`AC-L1.6`).
4. **Cho** thành viên lớp không phải giảng viên phụ trách (trợ giảng, sinh viên) gọi tạo/sửa bài tập, **thì** nhận `403 FORBIDDEN`; người ngoài lớp nhận `404 NOT_FOUND` cùng thông điệp với đối tượng không tồn tại (`CR-DOC-03` mục 3.2).

---

### US2 — Sinh viên bắt đầu làm bài tập với kiểm tra hạn nộp, giới hạn lượt đồng thời và tự động nộp khi hết hạn (Ưu tiên P1; US-L1, L03, AC-L1.2, AC-L1.3, BR-M3.02, BR-M3.03)

Là sinh viên của lớp, tôi muốn bắt đầu làm bài tập trong thời hạn cho phép và số lượt tối đa để hoàn thành yêu cầu môn học; hệ thống bảo đảm không vượt số lượt kể cả khi gửi nhiều yêu cầu đồng thời và tự động nộp bài khi chạm hạn cuối cùng.

**Vì sao ưu tiên này**: Đáp ứng trực tiếp tiêu chí cốt lõi `AC-L1.2` và `AC-L1.3`.

**Kiểm thử độc lập**: Sinh viên tạo lượt làm bài khi còn hạn -> thành công; tạo lượt khi quá hạn (`REJECT` hoặc quá `max_late_days`) -> `409 ASSIGNMENT_CLOSED`; 10 yêu cầu đồng thời khi `max_attempts = 2` -> đúng 2 lượt tạo thành công, 8 yêu cầu nhận `409 ATTEMPT_LIMIT`; lượt quá `effective_deadline` được `AutoSubmitAssignmentsTask` gọi `submitAttempt` sang M2.

**Kịch bản chấp nhận**:
1. **Cho** sinh viên thuộc lớp gọi `POST /v1/assignments/{assignmentId}/attempts` khi còn trong hạn cuối cho phép và số lượt đã dùng nhỏ hơn `max_attempts`, **khi** hệ thống khóa dòng `class_members` (`SELECT ... FOR UPDATE`), **thì** M3 gọi `createAttempt` sang M2 với `context = {type: ASSIGNMENT, ref: assignment:<id>}`, `quotaAccountRef = class:<classId>`, `deadline = hạn cuối cùng được phép`, `hintsEnabled = true`, `checkFeedback = FULL`, lưu `learning_attempts` với `effective_deadline` và trả `201 CREATED`.
2. **Cho** thời điểm hiện tại đã quá hạn cơ sở (`max(extended_due_at, due_at)` nếu có gia hạn riêng, ngược lại là `due_at`) và `late_policy = REJECT`, hoặc đã quá `hạn cơ sở + max_late_days` với `late_policy = ALLOW_LATE`, **khi** sinh viên tạo lượt mới, **thì** hệ thống từ chối với `409 ASSIGNMENT_CLOSED` (`AC-L1.2`, `BR-M3.02`).
3. **Cho** sinh viên đã dùng đủ `max_attempts` lượt (hoặc gửi nhiều yêu cầu đồng thời vượt `max_attempts`), **khi** gọi `POST /v1/assignments/{assignmentId}/attempts`, **thì** yêu cầu vượt quá bị từ chối với `409 ATTEMPT_LIMIT` (`AC-L1.3`, `BR-M3.03`).
4. **Cho** lượt làm bài tập đang ở trạng thái `ACTIVE` hoặc `LOST` và `now >= effective_deadline`, **khi** tác vụ định kỳ `AutoSubmitAssignmentsTask` chạy, **thì** M3 gọi `submitAttempt` sang M2 và chuyển trạng thái lượt sang `SUBMITTED` (`AC-L1.2`).
5. **Cho** người ngoài lớp gọi tạo lượt làm bài tập, **thì** nhận `404 NOT_FOUND` cùng thông điệp với bài tập không tồn tại; giảng viên hoặc trợ giảng của lớp gọi nhận `403 FORBIDDEN`.

---

### US3 — Tính điểm nộp muộn, điểm cao nhất và gia hạn riêng cho từng sinh viên (Ưu tiên P1; US-L1, L03, AC-L1.2, AC-L1.4, BR-M3.04)

Là giảng viên phụ trách, tôi muốn cấp gia hạn riêng cho sinh viên gặp lý do chính đáng; khi sinh viên nộp bài và M2 chấm xong, hệ thống tự tính điểm phạt nộp muộn theo hạn cơ sở của từng sinh viên và lấy điểm cao nhất trong các lượt đã chấm.

**Vì sao ưu tiên này**: Hoàn thiện yêu cầu chấm điểm công bằng `AC-L1.4` và nghiệp vụ gia hạn riêng trong `L03`.

**Kiểm thử độc lập**: Cấp gia hạn riêng cho sinh viên A -> sinh viên A vẫn tạo được lượt mới sau `due_at` chung mà không bị phạt nộp muộn nếu nộp trước `extended_due_at`; nhiều lượt `GRADED` có số ngày muộn khác nhau -> điểm bài tập bằng `MAX(final_score)`.

**Kịch bản chấp nhận**:
1. **Cho** giảng viên phụ trách gửi yêu cầu `POST /v1/assignments/{assignmentId}/extensions` với `userId` của sinh viên thuộc lớp, `extendedDueAt > dueAt` và `reason` không rỗng, **khi** lưu thành công, **thì** hạn cơ sở của sinh viên là `extended_due_at` (và cập nhật `effective_deadline` cho lượt đang làm nếu có).
2. **Cho** M3 nhận sự kiện `content.attempt.graded` của lượt `ASSIGNMENT`, **khi** `submitted_at` (hoặc `graded_at` nếu `submitted_at` rỗng) lớn hơn hạn cơ sở (`max(extended_due_at, due_at)` khi có gia hạn riêng, ngược lại `due_at`), **thì** tính `late_days = ceil((submitted_at - hạn_cơ_sở) / 24h)` (bằng `0` nếu đúng hạn) và `final_score = max(0, round(score * (1 - late_days * late_penalty_per_day), 2))` (`AC-L1.4`, `BR-M3.04`).
3. **Cho** sinh viên có nhiều lượt `GRADED` trên cùng bài tập (ví dụ lượt 1 nộp đúng hạn đạt 70 điểm, lượt 2 nộp muộn 1 ngày trừ 20% từ 95 còn 76 điểm, lượt 3 nộp muộn 2 ngày trừ 40% từ 90 còn 54 điểm), **khi** xem danh sách bài tập (`GET /v1/classes/{classId}/assignments`), **thì** điểm bài tập của sinh viên là `76.00` (`MAX(final_score)`) (`AC-L1.4`).

---

## 4. Yêu cầu

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| **FR-001** | Giảng viên phụ trách lớp (hoặc `ADMIN`) tạo và cập nhật bài tập của lớp gồm: `labId`, `versionId` (tùy chọn), `title`, `description`, `dueAt`, `maxAttempts` (`>= 1`), `latePolicy` (`REJECT` hoặc `ALLOW_LATE`), `latePenaltyPerDay` (`0..1`), `maxLateDays` (`>= 0`). | `L03`, `CR-MOD-M3 mục 3.1` |
| **FR-002** | Khi tạo bài tập hoặc đổi `dueAt` / `labId` của bài tập, hệ thống ước tính tải cao điểm trong khung `[dueAt - 3h, dueAt]` bằng `ceil(0.5 * sĩ_số_lớp)` (tỉ lệ `0.5` và cửa sổ `3h` cấu hình được), lấy `availableSlots` từ `GET /v1/capacity` của M1 trừ đi tổng số phiên ước tính của các bài tập khác trùng khung 3 giờ cùng `profile`, đồng thời so sánh với `classes.max_concurrent_sessions`. Nếu vượt ngưỡng và yêu cầu chưa gửi `confirmCapacityWarning = true`, bài tập chưa được lưu và trả HTTP `202 Accepted` kèm đối tượng `capacityWarning` chứa số liệu chi tiết; khi gửi lại với `confirmCapacityWarning = true`, bài tập được lưu và trả `201 Created` (tạo mới) hoặc `200 OK` (cập nhật). Khi M1 `getCapacity` trả `501 NOT_IMPLEMENTED` hoặc tạm lỗi kết nối, ghi log `WARN` và vẫn kiểm tra ngưỡng `classes.max_concurrent_sessions`. | `AC-L1.6`, `BR-M3.06`, `UC13` |
| **FR-003** | Giảng viên phụ trách lớp (hoặc `ADMIN`) cấp gia hạn riêng cho sinh viên thuộc lớp với `extendedDueAt > dueAt` và `reason` bắt buộc; trợ giảng và sinh viên bị từ chối `403 FORBIDDEN`. Khi cấp gia hạn lần sau cho cùng sinh viên trên cùng bài tập, hệ thống ghi đè gia hạn hiện tại (`UNIQUE (assignment_id, user_id)`) và tự động cập nhật `effective_deadline` cho các lượt đang hoạt động (`ACTIVE` / `LOST`) của sinh viên đó trên bài tập. | `L03`, `BR-M3.02` |
| **FR-004** | Sinh viên của lớp bắt đầu lượt làm bài tập qua `POST /v1/assignments/{assignmentId}/attempts`; hệ thống kiểm tra hạn nộp cơ sở + chính sách quá hạn (`409 ASSIGNMENT_CLOSED`), khóa dòng `class_members` (`SELECT ... FOR UPDATE`) và kiểm tra `max_attempts` (`409 ATTEMPT_LIMIT`), sau đó gọi `createAttempt` sang M2 với `context = {type: ASSIGNMENT, ref: assignment:<id>}`, `quotaAccountRef = class:<classId>`, `deadline = hạn cuối cùng được phép`, `hintsEnabled = true`, `checkFeedback = FULL`. | `AC-L1.2`, `AC-L1.3`, `BR-M3.02`, `BR-M3.03` |
| **FR-005** | Khi nhận sự kiện `content.attempt.graded` của lượt `ASSIGNMENT`, M3 tính `late_days` và `final_score` theo `BR-M3.04`, làm tròn 2 chữ số thập phân, không âm. Điểm hiển thị của bài tập là `MAX(final_score)` của các lượt `GRADED`. | `AC-L1.4`, `BR-M3.04` |
| **FR-006** | Tác vụ định kỳ `AutoSubmitAssignmentsTask` (chu kỳ 1 phút, dùng ShedLock khóa `learning_auto_submit_assignments`) quét các lượt `ASSIGNMENT` ở trạng thái `ACTIVE` hoặc `LOST` có `effective_deadline <= now` và gọi `submitAttempt` sang M2. | `AC-L1.2`, `CR-MOD-M3 mục 8` |
| **FR-007** | Giao diện tab Bài tập trong `ClassDetailPage` hiển thị danh sách bài tập cho sinh viên (`SCR-11`: hạn nộp theo giờ `Asia/Ho_Chi_Minh`, gia hạn riêng nếu có, số lượt đã dùng/tối đa, điểm cao nhất, nút Bắt đầu) và cho giảng viên/trợ giảng (`SCR-22`: tạo/sửa bài tập, hộp cảnh báo tải cao điểm kèm nút xác nhận lưu, quản lý gia hạn riêng và số sinh viên đã nộp). Toàn bộ văn bản và lỗi (`ASSIGNMENT_CLOSED`, `ATTEMPT_LIMIT`) đi qua khóa dịch `vi`/`en`. | `SCR-11`, `SCR-22`, `AC-P2.1`, `AC-P2.3` |

### Thực thể chính

- **BaiTap (`assignments`)**: Gắn với một lớp học (`class_id`) và bài lab (`lab_id`, tùy chọn `version_id`), lưu `title`, `description`, `due_at`, `max_attempts`, `late_policy`, `late_penalty_per_day`, `max_late_days`.
- **GiaHanBaiTap (`assignment_extensions`)**: Gia hạn riêng của một sinh viên (`user_id`) cho một bài tập (`assignment_id`), lưu `extended_due_at`, `reason`, `granted_by`, `created_at`.
- **LuotLamBai (`learning_attempts`)**: Tái sử dụng bảng đã tạo từ `V3` với `context_type = ASSIGNMENT`, `context_ref = assignment:<id>`, `context_id = assignment.id`, `effective_deadline`, `late_days`, `final_score`.

---

## 5. Tiêu chí thành công

| Mã | Tiêu chí | Cách đo |
|---|---|---|
| **SC-001** | 100% yêu cầu tạo lượt sau hạn cuối cho phép bị từ chối `409 ASSIGNMENT_CLOSED` và lượt quá `effective_deadline` được `AutoSubmitAssignmentsTask` gọi `submitAttempt`. | Kiểm thử tích hợp `AssignmentDeadlineTest` mang mã `AC_L1_2`, `BR_M3_02` |
| **SC-002** | Với 10 yêu cầu đồng thời của cùng sinh viên khi `max_attempts = 2`, đúng 2 lượt tạo thành công và 8 yêu cầu nhận `409 ATTEMPT_LIMIT`. | Kiểm thử tích hợp đồng thời `AssignmentConcurrencyTest` mang mã `AC_L1_3`, `BR_M3_03` |
| **SC-003** | Điểm bài tập tính chính xác `late_days`, `final_score` và lấy điểm cao nhất trong mọi tổ hợp lượt đúng hạn / nộp muộn. | Kiểm thử đơn vị `AssignmentScoringTest` mang mã `AC_L1_4`, `BR_M3_04` |
| **SC-004** | Giao bài tập hoặc đổi hạn nộp có tải ước tính vượt sức chứa M1 hoặc giới hạn lớp trả cảnh báo kèm số liệu khi chưa xác nhận, và lưu thành công khi xác nhận. | Kiểm thử tích hợp `AssignmentCapacityWarningTest` mang mã `AC_L1_6`, `BR_M3_06` |

---

## 6. Trường hợp biên

| Trường hợp | Xử lý |
|---|---|
| `late_policy = REJECT` nhưng người gọi gửi `maxLateDays > 0` hoặc `latePenaltyPerDay > 0` | Chuẩn hóa về `maxLateDays = 0`, `latePenaltyPerDay = 0` khi lưu. |
| `late_policy = ALLOW_LATE` với `maxLateDays = 0` | Từ chối `400 VALIDATION_FAILED` (cho phép nộp muộn phải có `maxLateDays >= 1`). |
| `late_days * late_penalty_per_day >= 1` | `final_score` chặn dưới tại `0.00` (không âm). |
| `GET /v1/capacity` của M1 trả `501 NOT_IMPLEMENTED` (chế độ `docker` của M1) hoặc tạm lỗi mạng | Ghi log `WARN`, không chặn lưu bài tập do M1 chưa hiện thực sức chứa; vẫn kiểm tra cảnh báo theo `classes.max_concurrent_sessions`. |
| M2 `submitAttempt` trả `409 ATTEMPT_STATE_CONFLICT` khi `AutoSubmitAssignmentsTask` quét lượt đã được sinh viên nộp ngay trước đó | Bắt lỗi hợp lệ và cập nhật/bỏ qua an toàn mà không làm dừng vòng quét các lượt khác. |
| `due_at` nằm trong quá khứ khi tạo bài tập mới | Từ chối `400 VALIDATION_FAILED`. |
| Sinh viên chưa đăng nhập lần đầu (`user_id IS NULL`) được chọn gia hạn | Từ chối `400 VALIDATION_FAILED` hoặc yêu cầu chọn sinh viên đã có `user_id` (lưu `user_id` trong `assignment_extensions`). |
| Giảng viên dời `due_at` chung muộn hơn `extended_due_at` đã cấp trước đó | Hạn nộp cơ sở tính bằng `max(extended_due_at, due_at)` để sinh viên đã được gia hạn không có hạn sớm hơn cả lớp (`BR-M3.02`). |
| Cấp gia hạn riêng khi sinh viên đang có lượt mở (`ACTIVE`/`LOST`) | `deadline` của phiên đã gửi sang M2 lúc tạo lượt không tự kéo dài vì `contracts/content-api.yaml` hiện chưa có operation sửa `deadline`; gia hạn áp dụng đầy đủ cho lượt tạo mới sau khi cấp, và giao diện cấp gia hạn hiển thị lưu ý này cho giảng viên. |
| Gửi lại `POST /v1/assignments/{assignmentId}/attempts` với cùng `Idempotency-Key` | M3 lưu `idempotency_key` duy nhất theo `user_id` trên `learning_attempts` và tra cứu ngay sau khi khóa `class_members` (trước khi kiểm tra hạn nộp và `max_attempts`). Lặp lại đúng bài tập trả về nguyên bản ghi hiện có kể cả khi `max_attempts = 1` hoặc đã quá `finalCutoffAt`; tái sử dụng khóa cho đối tượng khác trả `422 IDEMPOTENCY_KEY_REUSED` (`CR-DOC-03` mục 3.3). |

---

## 7. Giả định và phụ thuộc

- **Module M1 (`runtime-api`)**: Operation `GET /v1/capacity` (`CapacityApi.getCapacity`). Ở chế độ `docker` giai đoạn đầu có thể trả `501 NOT_IMPLEMENTED`; kiểm thử tích hợp dùng mock/stub `CapacityApi`.
- **Module M2 (`content-service`)**: Operation `POST /v1/attempts` (`createAttempt`), `POST /v1/attempts/{attemptId}/submit` (`submitAttempt`) và sự kiện `content.attempt.graded`.
- **Thời điểm nộp (`submitted_at`) khi chấm điểm nộp muộn**: Sự kiện `content.attempt.graded` trong `contracts/events.asyncapi.yaml` không mang trường thời điểm nộp riêng, nên đối với lượt sinh viên tự nộp (`submitted_at` rỗng phía M3) thời điểm nộp được lấy bằng `gradedAt` của sự kiện (chấp nhận được vì M2 chấm ngay lúc nộp). Tại bước tính phạt (`applyAssignmentLatePenalty`), mốc nộp luôn được chặn bằng `min(submitted_at ?? graded_at, effective_deadline)` để không tính dư ngày phạt bất kể `content.attempt.graded` đến trước hay sau `AutoSubmitAssignmentsTask`.
- **Module M3 (Issue #40, #41)**: Phụ thuộc bảng `classes`, `class_members`, `published_labs`, `learning_attempts` và `ContentEventHandlerService`.
