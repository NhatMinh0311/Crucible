# Đặc tả: Hàng đợi, hạn mức giờ máy và đặt trước tài nguyên

| Thuộc tính | Giá trị |
|---|---|
| Mã | 006-runtime-hang-doi-han-muc |
| Module | M1 |
| Mốc | MB (#19), MC (#21) |
| Trạng thái | Đã duyệt (12/12/2026) |
| Ngày lập | 12/12/2026 |
| Issue | #19, #21 |
| Tài liệu liên quan | R04–R07; AC-R2.1–AC-R2.8, AC-L2.1, AC-L2.13; BR-M1.2–BR-M1.8, BR-M1.18–BR-M1.21, BR-M1.28, BR-M1.32; CR-MOD-M1 mục 5.1, 5.2, 7, 8, 10, 12; CR-DOC-01 mục 5.6; CR-DOC-03 mục 3, 5.2; ADR-0007 |
| Yêu cầu ban đầu | #19 "Hàng đợi ưu tiên, hạn mức giờ máy, sức chứa, đặt trước tài nguyên cho kỳ thi, kéo sẵn image"; #21 "Trần hạn mức theo giảng viên, ngân sách đặt trước, gợi ý khung giờ còn đủ chỗ" |

## 1. Mục tiêu

Hiện tại `runtime-api` dựng môi trường ngay khi nhận yêu cầu tạo phiên, không giới hạn số phiên và không tính giờ máy.
Đặc tả này đưa vào mô hình sức chứa theo bộ nhớ của máy phiên, hàng đợi có ưu tiên, hạn mức theo tài khoản hạn mức phân
cấp (giảng viên, lớp), sổ giờ máy và đặt trước tài nguyên cho kỳ thi kèm kéo sẵn image.

M3 cần các operation đặt trước, sức chứa và hạn mức để hiện thực kỳ thi (#45) và hạn mức lớp (BR-M3.26). Các operation
này hiện trả 501 `NOT_IMPLEMENTED`.

#19 và #21 được gộp vào một đặc tả vì dùng chung bảng tài khoản hạn mức và phép kiểm tra đặt trước: ngân sách chỗ × giờ
(#21) là điều kiện của tạo và đổi đặt trước (#19).

## 2. Phạm vi

| Thuộc phạm vi | Ngoài phạm vi |
|---|---|
| Mô hình sức chứa theo bộ nhớ, `LAB_RESERVED_MEMORY` (CR-MOD-M1 mục 5.1) | Sửa tham số qua `/v1/settings`, lịch sử, bộ nhớ đệm 30 giây (#20); đặc tả này đọc tham số qua một giao diện có giá trị mặc định |
| Hàng đợi `PENDING` theo ưu tiên, vị trí trong hàng đợi, `QUEUE_TIMEOUT` | Trang quản trị phiên và sức chứa (#24) |
| Hạn mức giờ máy, phiên đồng thời, sổ giờ máy | Lấy mẫu CPU, `listResourceViolations` (#22) |
| Tài khoản hạn mức phân cấp, `listQuotaAccounts`, `getQuotaAccount`, `putQuotaAccount` | Mất máy phiên, sức chứa bằng 0 khi mất kết nối (BR-M1.11, #23) |
| Đặt trước: `createReservation`, `getReservation`, `resizeReservation`, `cancelReservation` | Đo thời gian sẵn sàng p50, p95 (S2, #7) và chi phí sandbox thực tế (S5, #10) |
| `getCapacity`, `findCapacityWindows` | Nhóm môi trường ấm (RK2) |
| Nhận `content.lab.published` và `learning.exam.closed` qua RabbitMQ, bảng `inbox` | Kéo sẵn image trên nhiều máy phiên |
| Kéo sẵn image khi bài lab được xuất bản và khi có đặt trước (ADR-0007) | |

## 3. Câu chuyện người dùng

### US1 — Phiên chờ khi máy phiên hết chỗ, được cấp theo ưu tiên (ưu tiên P1)

Khi máy phiên không còn đủ bộ nhớ, yêu cầu tạo phiên vẫn được nhận và nằm ở pha `PENDING`. Phiên được cấp khi có chỗ,
theo thứ tự `EXAM` > `PRACTICE` > `LAB_CI` rồi theo thời điểm tạo. Học viên thấy vị trí của mình trong hàng đợi.

**Vì sao ưu tiên này**: không có giới hạn, một lớp đông cùng bắt đầu làm bài sẽ làm cạn bộ nhớ của `cr-lab` và hỏng mọi
phiên đang chạy.

**Kiểm thử độc lập**: đặt bộ nhớ của máy phiên trong trình điều khiển giả đủ cho hai phiên, tạo bốn phiên khác ưu tiên.

**Kịch bản chấp nhận**:

1. **Cho** máy phiên còn chỗ cho đúng hai phiên `small`, **khi** tạo ba phiên `PRACTICE`, **thì** hai phiên được dựng,
   phiên thứ ba ở `PENDING` với `queuePosition = 1` (AC-R2.1).
2. **Cho** một phiên `PRACTICE` và một phiên `EXAM` (tạo sau) cùng chờ, **khi** một phiên đang chạy kết thúc, **thì**
   phiên `EXAM` được cấp trước (BR-M1.4).
3. **Cho** hàng đợi có phiên chờ, **khi** vòng xếp hàng chạy, **thì** không phiên đang chạy nào bị dừng (BR-M1.5).
4. **Cho** phiên ở `PENDING` quá `queue.timeoutMinutes`, **khi** vòng xếp hàng chạy, **thì** phiên chuyển `FAILED` với
   lý do `QUEUE_TIMEOUT` và phát `runtime.session.failed` (AC-R2.3, BR-M1.8).

---

### US2 — Hạn mức giờ máy và số phiên đồng thời (ưu tiên P1)

Mỗi phiên tính vào một tài khoản hạn mức. Phiên `PRACTICE` bị từ chối khi tài khoản đã dùng hết giờ máy của tuần hoặc
đạt số phiên đồng thời. Giờ máy của mỗi phiên được ghi vào sổ khi phiên kết thúc.

**Vì sao ưu tiên này**: R05; giảng viên cần chia giờ máy cho các lớp và nền tảng cần chặn một lớp dùng hết máy.

**Kiểm thử độc lập**: tài khoản với `weeklyMinutes = 10`, ghi sẵn 10 phút vào sổ, tạo phiên `PRACTICE` và `EXAM`.

**Kịch bản chấp nhận**:

1. **Cho** tài khoản đã dùng hết `weeklyMinutes` của tuần, **khi** tạo phiên `PRACTICE`, **thì** trả 402
   `QUOTA_EXHAUSTED`; tạo phiên `EXAM` vẫn được (AC-R2.4, BR-M1.2).
2. **Cho** tài khoản có `maxConcurrentSessions = 1` và một phiên chưa kết thúc, **khi** tạo phiên `PRACTICE` thứ hai
   (học viên khác), **thì** trả 402 `QUOTA_EXHAUSTED`.
3. **Cho** phiên `READY` lúc 10:00:00, **khi** kết thúc lúc 10:20:01 (kể cả `OUT_OF_MEMORY`, `ENVIRONMENT_FAILED`),
   **thì** sổ có một dòng 21 phút cho tài khoản và tuần chứa thời điểm kết thúc (AC-R2.5, BR-M1.3).
4. **Cho** phiên chưa từng `READY`, **khi** kết thúc, **thì** sổ ghi 0 phút.
5. **Cho** `quotaAccountRef` chưa tồn tại, **khi** tạo phiên, **thì** tài khoản gốc được tạo với giá trị `quota.default*`
   và phiên được nhận (điểm đã làm rõ, mục 8).

---

### US3 — Đặt trước tài nguyên cho kỳ thi (ưu tiên P1)

M3 đặt trước số chỗ cho kỳ thi khi lên lịch. Trong khung giữ chỗ, phần đặt trước chỉ cấp cho phiên `EXAM` của kỳ thi
đó. Đặt trước bị từ chối khi không đủ sức chứa (kèm số chỗ cần, số chỗ còn) hoặc khi vượt ngân sách chỗ × giờ của giảng
viên. M3 đổi được số chỗ, khung giờ và hủy đặt trước.

**Vì sao ưu tiên này**: R07, AC-L2.1; là điều kiện để M3 làm #45.

**Kiểm thử độc lập**: sức chứa giả 10 chỗ, đặt trước 8 chỗ, tạo phiên `PRACTICE` và `EXAM` trong khung giữ chỗ.

**Kịch bản chấp nhận**:

1. **Cho** sức chứa 10 chỗ và `reservation.maxCapacityRatio = 0,8`, **khi** đặt trước 9 chỗ, **thì** trả 409
   `CAPACITY_UNAVAILABLE` với `capacity.requiredSlots = 9`, `capacity.availableSlots = 8` (AC-L2.1, BR-M1.7).
2. **Cho** đặt trước 8 chỗ đang trong khung giữ chỗ và 2 chỗ còn lại đã có phiên `PRACTICE`, **khi** tạo phiên `EXAM`
   có `reservationRef` của đặt trước, **thì** phiên được cấp ngay; phiên `PRACTICE` mới phải chờ (AC-R2.2, BR-M1.6).
3. **Cho** đặt trước 8 chỗ đã dùng hết 8, **khi** sinh viên thứ 9 vào thi, **thì** phiên được cấp từ sức chứa chung với
   ưu tiên `EXAM` (AC-L2.13).
4. **Cho** phiên `PRACTICE` 60 phút tạo lúc 8:30 và đặt trước bắt đầu giữ chỗ lúc 8:45, **khi** cấp phiên, **thì** chỗ
   đặt trước được trừ như đã giữ (điểm đã làm rõ, mục 8).
5. **Cho** ngân sách tháng 300 chỗ × giờ đã dùng 280, **khi** đặt trước 30 chỗ trong 1 giờ, **thì** trả 402
   `RESERVATION_BUDGET_EXHAUSTED`; **khi** hủy một đặt trước 20 chỗ × giờ chưa bắt đầu, **thì** ngân sách đã dùng giảm
   còn 260 (AC-R2.7, BR-M1.20).
6. **Cho** đặt trước 30 chỗ có 25 phiên đang dùng, **khi** giảm còn 20, **thì** trả 409 `RESERVATION_SLOTS_IN_USE`;
   **khi** tăng vượt sức chứa hoặc ngân sách, **thì** bị từ chối và số chỗ giữ nguyên (AC-L2.13, BR-M1.28).
7. **Cho** đặt trước bắt đầu lúc 9:00 với `leadMinutes = 15`, **khi** đổi khung giờ lúc 8:50, **thì** trả 409
   `RESERVATION_STARTED`; đổi lúc 8:40 sang khung chồng lấn một phần với khung cũ không bị từ chối vì chính đặt trước đó
   (BR-M1.32).
8. **Cho** sự kiện `learning.exam.closed` của kỳ thi, **khi** M1 nhận, **thì** đặt trước thôi giữ chỗ; ngân sách không
   được hoàn lại (BR-M1.20).
9. **Cho** khung giờ hỏi, **khi** gọi `findCapacityWindows`, **thì** nhận tối đa `limit` khung giờ gần nhất bắt đầu tại
   mốc 30 phút, nằm trọn trong `dailyStart`–`dailyEnd` giờ Việt Nam, còn đủ `slots` chỗ (AC-L2.1).

---

### US4 — Trần hạn mức của giảng viên chia cho các lớp (ưu tiên P2)

Quản trị viên đặt trần cho giảng viên. M3 chia hạn mức cho từng lớp trong trần đó. Tổng giờ máy chia cho các lớp không
vượt trần; tổng phiên đang chạy của các lớp không vượt số phiên đồng thời của trần.

**Vì sao ưu tiên này**: R05, AC-R2.6–AC-R2.8; M3 đã gọi `getQuotaAccount` (#40) và sẽ gọi `putQuotaAccount` khi tạo lớp.

**Kiểm thử độc lập**: tài khoản `instructor:a` 600 phút; hai lớp đồng thời xin 400 phút.

**Kịch bản chấp nhận**:

1. **Cho** trần 600 phút, **khi** hai yêu cầu đồng thời đặt 400 phút cho hai lớp, **thì** đúng một yêu cầu thành công,
   yêu cầu kia trả 422 `QUOTA_CEILING_EXCEEDED` (AC-R2.6, BR-M1.18).
2. **Cho** trần có `maxConcurrentSessions = 3` và ba phiên chưa kết thúc rải ở hai lớp, **khi** tạo phiên `PRACTICE` ở
   lớp thứ ba, **thì** trả 402 `QUOTA_EXHAUSTED` (AC-R2.6, BR-M1.19).
3. **Cho** token có scope `runtime.quota.write`, **khi** ghi tài khoản không có `parentRef`, **thì** trả 403; vai trò
   `ADMIN` ghi được (AC-R2.8, BR-M1.21).
4. **Cho** `parentRef` chưa tồn tại, **khi** M3 ghi hạn mức lớp, **thì** tài khoản cha được tạo với `quota.default*`.
5. **Cho** tài khoản cha có hai lớp, **khi** đọc, **thì** có `allocatedWeeklyMinutes`, `monthlyReservationSlotHours`,
   `usedReservationSlotHoursThisMonth` gồm đặt trước của các lớp.

---

### US5 — Kéo sẵn image (ưu tiên P2)

Image của bài lab được kéo lên máy phiên khi bài lab được xuất bản và khi có đặt trước, để phiên đầu tiên không chờ kéo
image (ADR-0007, R06).

**Vì sao ưu tiên này**: kéo image có thể mất hàng chục giây; cả lớp vào thi cùng lúc mà image chưa có sẽ vượt Q1.

**Kiểm thử độc lập**: phát `content.lab.published` với image chưa có trên máy, chờ image xuất hiện.

**Kịch bản chấp nhận**:

1. **Cho** sự kiện `content.lab.published` với `image`, **khi** M1 nhận, **thì** image được kéo lên máy phiên; sự kiện
   trùng `id` không kéo lại.
2. **Cho** đặt trước có `warmImages`, **khi** tạo đặt trước, **thì** các image được kéo lên máy phiên.
3. **Cho** image ngoài `SESSION_IMAGE_PREFIXES` hoặc capability ngoài `SESSION_ALLOWED_CAPABILITIES`, **khi** tạo đặt
   trước, **thì** trả 422 `ENVIRONMENT_NOT_ALLOWED`.

## 4. Yêu cầu chức năng

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| FR-001 | Bộ nhớ dành cho phiên = tổng bộ nhớ của máy phiên (`docker info`) − `LAB_RESERVED_MEMORY`. Chi phí phiên = bộ nhớ của mức tài nguyên + `SANDBOX_OVERHEAD_MEMORY`, cộng 32 MiB + `SANDBOX_OVERHEAD_MEMORY` khi phiên `network: mirror` và `MIRROR_CONTAINER` khác rỗng. Chi phí một chỗ đặt trước = chi phí phiên `mirror` của mức tài nguyên khi `MIRROR_CONTAINER` khác rỗng | CR-MOD-M1 mục 5.1; mục 8 |
| FR-002 | Phiên mới ở `PENDING`; vòng xếp hàng chạy khi có phiên mới, khi phiên kết thúc và mỗi 5 giây, cấp phiên theo BR-M1.4. Một phiên không cấp được chặn mọi phiên cùng hoặc thấp ưu tiên hơn dùng sức chứa chung; phiên dùng chỗ đặt trước vẫn được xét | BR-M1.4, BR-M1.5; CR-MOD-M1 mục 5.2 |
| FR-003 | Phiên dùng sức chứa chung được cấp khi chi phí của nó không vượt bộ nhớ còn trống trong suốt khoảng `[bây giờ, bây giờ + ttlMinutes]` sau khi trừ phần chưa dùng của mọi đặt trước có khung giữ chỗ chồng lấn khoảng đó | BR-M1.6; mục 8 |
| FR-004 | Phiên `EXAM` có `reservationRef` của đặt trước đang trong khung giữ chỗ, cùng mức tài nguyên, còn chỗ chưa dùng, được cấp vào chỗ đặt trước; nếu không thì dùng sức chứa chung | BR-M1.6, AC-L2.13 |
| FR-005 | `getSession` trả `queuePosition` (từ 1) của phiên `PENDING` theo thứ tự của FR-002 | R04 |
| FR-006 | Phiên `PENDING` quá `queue.timeoutMinutes` chuyển `FAILED`, lý do `QUEUE_TIMEOUT`, phát `runtime.session.failed` | BR-M1.8 |
| FR-007 | Tạo phiên `PRACTICE` trả 402 `QUOTA_EXHAUSTED` khi tổng phút trong sổ của tài khoản trong tuần hiện tại ≥ `weeklyMinutes` (với tài khoản gốc: `weeklyMinutes` trừ tổng `weeklyMinutes` đã chia cho tài khoản con, sửa đổi 16/12/2026), hoặc số phiên chưa kết thúc của tài khoản ≥ `maxConcurrentSessions`, hoặc số phiên chưa kết thúc của tài khoản gốc và mọi tài khoản con ≥ `maxConcurrentSessions` của tài khoản gốc. Kiểm tra trong transaction có khóa dòng tài khoản gốc | BR-M1.2, BR-M1.19 |
| FR-008 | Khi phiên kết thúc (`TERMINATED`, `FAILED`, `LOST`), ghi một dòng sổ: số phút làm tròn lên từ `readyAt` tới `endedAt`, 0 nếu chưa từng `READY`, tuần bắt đầu 00:00 thứ Hai giờ Việt Nam chứa `endedAt`; cùng transaction với chuyển pha | BR-M1.3 |
| FR-009 | `quotaAccountRef` của phiên hoặc đặt trước chưa tồn tại được tạo thành tài khoản gốc với `quota.default*` | mục 8 |
| FR-010 | `putQuotaAccount`: `ADMIN` ghi mọi tài khoản; scope `runtime.quota.write` không ghi được tài khoản gốc đã có, trừ tài khoản `class:` do FR-009 tự tạo chưa có đặt trước còn mở (sửa đổi 16/12/2026), và chỉ ghi tài khoản có `parentRef` và không đang có tài khoản con (trần của giảng viên); tài khoản cha phải là tài khoản gốc (hai cấp); tổng `weeklyMinutes` của các tài khoản con không vượt tài khoản cha (cả khi giảm trần của cha) — 422 `QUOTA_CEILING_EXCEEDED`; cha chưa có thì tạo với `quota.default*`; `monthlyReservationSlotHours` chỉ nhận ở tài khoản không có cha | BR-M1.18, BR-M1.21 |
| FR-011 | `getQuotaAccount`, `listQuotaAccounts` trả mức sử dụng: phút đã dùng tuần này, số phiên chưa kết thúc (tài khoản gốc gồm cả tài khoản con), phần đã chia, ngân sách đặt trước đã dùng trong tháng | Hợp đồng `QuotaAccount` |
| FR-012 | `createReservation` kiểm tra: image theo `SESSION_IMAGE_PREFIXES`, capability theo `SESSION_ALLOWED_CAPABILITIES` (422); `startsAt` trong tương lai và trước `endsAt` (400); tổng chi phí chỗ của các đặt trước có khung giữ chỗ chồng lấn tại mọi thời điểm không vượt `reservation.maxCapacityRatio` × bộ nhớ dành cho phiên (409 kèm `capacity`); ngân sách tháng của tài khoản gốc (402). Có `Idempotency-Key` | BR-M1.7, BR-M1.20 |
| FR-013 | Chỗ × giờ = `slots` × số giờ của khung, làm tròn lên theo nửa giờ; tính vào tháng dương lịch giờ Việt Nam chứa `startsAt`, ở tài khoản gốc. Hủy trước `startsAt` hoàn lại; kết thúc sớm do kỳ thi đóng hoặc hủy sau `startsAt` không hoàn lại | BR-M1.20 |
| FR-014 | `resizeReservation` theo BR-M1.28, BR-M1.32 trong một transaction có khóa dòng đặt trước và tài khoản gốc; bị từ chối thì không trường nào đổi | BR-M1.28, BR-M1.32 |
| FR-015 | `cancelReservation` đánh dấu đã hủy, phiên đang chạy không bị ảnh hưởng; gọi lại trả 204 | Hợp đồng |
| FR-016 | `getCapacity` trả `totalSlots` = bộ nhớ dành cho phiên / chi phí chỗ, `reservedSlots` = số chỗ đặt trước lớn nhất cùng lúc trong khung hỏi, `availableSlots` = `totalSlots` − `reservedSlots` (phần dành cho phiên không thuộc đặt trước; số chỗ còn đặt trước được theo BR-M1.7 trả trong lỗi `CAPACITY_UNAVAILABLE` và `findCapacityWindows`) | CR-MOD-M1 mục 5.1 |
| FR-017 | `findCapacityWindows` duyệt mốc 30 phút từ `from` trong 14 ngày, bỏ khung ra ngoài `dailyStart`–`dailyEnd` giờ Việt Nam, trả `limit` khung đầu tiên có `availableSlots` ≥ `slots` | CR-MOD-M1 mục 5.1 |
| FR-018 | Kiểm tra sức chứa khi cấp phiên và khi ghi đặt trước chạy tuần tự qua một khóa của CSDL, để hai thao tác đồng thời không cùng vượt giới hạn | CR-MOD-M1 mục 5.1 |
| FR-019 | Nhận `content.lab.published`, `learning.exam.closed` từ hàng đợi quorum `runtime.events`; loại trùng bằng `crucible_inbox`, bỏ sự kiện cũ theo `sequence` của `subject`; lỗi thử lại 5 lần (1, 5, 30, 120, 600 giây) rồi chuyển `runtime.events.dlq` | CR-DOC-03 mục 5.2 |
| FR-020 | Kéo sẵn image của `content.lab.published` và `warmImages` của đặt trước, chạy nền, lỗi được ghi nhật ký và thử lại khi có sự kiện sau | ADR-0007 |
| FR-021 | Đọc đặt trước, sức chứa: scope `runtime.reservations.write` hoặc vai trò `ADMIN`. Đọc tài khoản hạn mức: scope `runtime.quota.write` hoặc vai trò `ADMIN` | CR-DOC-03 mục 3.2 |

## 5. Tiêu chí thành công

| Mã | Tiêu chí | Cách đo |
|---|---|---|
| SC-001 | Mỗi `AC-*`, `BR-*` ở mục Tài liệu liên quan có kiểm thử mang mã | Tìm mã trong `*_test.go` |
| SC-002 | 50 yêu cầu tạo phiên đồng thời với sức chứa 10 chỗ: không lúc nào quá 10 phiên được cấp | Kiểm thử tích hợp với trình điều khiển giả |
| SC-003 | 20 yêu cầu đặt trước đồng thời: tổng chỗ không vượt giới hạn của BR-M1.7 | Kiểm thử tích hợp |
| SC-004 | Vòng xếp hàng với 200 phiên chờ chạy dưới 200 ms | Kiểm thử đo thời gian |
| SC-005 | Các operation đặt trước, sức chứa, hạn mức không còn trả 501 và khớp `contracts/runtime-api.yaml` | Kiểm thử hợp đồng hiện có |

## 6. Trường hợp biên

| Trường hợp | Xử lý |
|---|---|
| Phiên `EXAM` có `reservationRef` khác mức tài nguyên của đặt trước | Dùng sức chứa chung |
| Phiên `EXAM` có `reservationRef` mà đặt trước chưa vào khung giữ chỗ, đã hủy hoặc không tồn tại | Dùng sức chứa chung |
| Phiên dùng chỗ đặt trước còn chạy sau `endsAt` | Từ `endsAt`, chi phí của phiên tính vào sức chứa chung như phiên thường |
| Một phiên cần nhiều bộ nhớ hơn toàn bộ bộ nhớ dành cho phiên | Không bao giờ cấp được; chờ tới `QUEUE_TIMEOUT` |
| Máy phiên tăng hoặc giảm bộ nhớ | Đọc lại `docker info` mỗi vòng theo dõi; đặt trước đã tạo được giữ dù vượt giới hạn mới (như BR-M1.7 khi tham số giảm) |
| `docker info` lỗi | Giữ giá trị lần trước; chưa đọc được lần nào thì không cấp phiên |
| Gia hạn phiên luyện tập kéo dài vào khung giữ chỗ | Không xét lại sức chứa (BR-M1.10 không có điều kiện này); phiên thi có thể phải chờ |
| `reservationRef` trùng với đặt trước chưa hủy | 400 `VALIDATION_FAILED`; đặt trước đã hủy không chặn việc tạo lại cùng `reservationRef` |
| Hai lần `learning.exam.closed` của cùng kỳ thi | Lần sau không đổi gì |
| Đặt trước hết hạn `endsAt` | Thôi giữ chỗ; `resizeReservation` trả `RESERVATION_CLOSED` |
| Tài khoản con đổi tài khoản cha (đổi giảng viên phụ trách, BR-M3.26) | Kiểm tra trần ở tài khoản cha mới; số phiên đang chạy chuyển theo |
| Phiên đã kết thúc trước khi có bảng sổ | Không ghi sổ ngược |

## 7. Giả định và phụ thuộc

- Tham số `queue.timeoutMinutes`, `reservation.maxCapacityRatio`, `reservation.leadMinutes`, `quota.default*` lấy giá trị
  mặc định của CR-DOC-01 mục 5.6 cho tới khi #20 hiện thực `/v1/settings`. Mã đọc tham số qua một giao diện để #20 chỉ
  thay phần nguồn dữ liệu.
- `SANDBOX_OVERHEAD_MEMORY` dùng 64 MiB trên môi trường chuẩn cho tới khi có S5. CR-DOC-06 yêu cầu S2, S5 xong trước đặt
  trước tài nguyên; đặc tả này dùng giá trị cấu hình được để không bị chặn bởi việc triển khai `cr-server`, và cập nhật
  giá trị khi có số đo.
- Đặc tả dựa trên nhánh của #13 (PR #60): cấu hình chi phí sandbox và bộ chuyển tiếp mạng `mirror`.
- M3 dùng `quotaAccountRef` dạng `class:<id>`, `instructor:<id>`; M2 dùng `instructor:<id>` cho chạy thử và
  `system:lab-ci` cho kiểm thử xuất bản (CR-MOD-M2 mục 2.1, PR #59).

## 8. Điểm đã làm rõ

### Phiên 12/12/2026

- Hỏi: phiên hoặc đặt trước với `quotaAccountRef` chưa tồn tại (giảng viên mới chạy thử bài lab, `system:lab-ci` lần
  đầu)? → Trả lời: tự tạo tài khoản gốc với `quota.default*`, như BR-M1.21 làm với tài khoản cha.
- Hỏi: chỗ đặt trước có tính chi phí bộ chuyển tiếp của mạng `mirror` (khoảng 96 MiB) khi M1 không biết bài thi có dùng
  `mirror`? → Trả lời: tính luôn, để sinh viên có chỗ đặt trước không phải chờ; không đổi hợp đồng.
- Hỏi: cấp phiên trước khung giữ chỗ có xét đặt trước sắp bắt đầu trong thời gian dự kiến của phiên? → Trả lời: có,
  xét khoảng `[bây giờ, bây giờ + ttlMinutes]`; gia hạn không xét lại.
