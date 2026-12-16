# Kế hoạch: Hàng đợi, hạn mức giờ máy và đặt trước tài nguyên

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/006-runtime-hang-doi-han-muc/spec.md` |
| Module | M1 |
| Ngày lập | 12/12/2026 |

## 1. Tóm tắt

Thêm một gói tính toán thuần (`capacity`) cho chi phí phiên, dòng thời gian đặt trước, quyết định cấp phiên và tìm khung
giờ; tầng phiên dùng gói này trong vòng xếp hàng. Thêm ba bảng nghiệp vụ (tài khoản hạn mức, sổ giờ máy, đặt trước), bảng
`inbox` và ba cột của `sessions` bằng migration mới. Hiện thực mười operation đang trả 501 và bộ nhận sự kiện RabbitMQ.
Không đổi hợp đồng.

## 2. Bối cảnh kỹ thuật

| Mục | Giá trị |
|---|---|
| Ngôn ngữ, phiên bản | Go theo `services/runtime/go.mod` |
| Thư viện chính | Đang dùng: `pgx/v5`, `amqp091-go`, `golang-migrate`, `oapi-codegen`; không thêm thư viện |
| Lưu trữ | PostgreSQL, CSDL `runtime`; migration `0002_queue_quota_reservations` |
| Kiểm thử | Đơn vị cho gói `capacity`; tích hợp với Testcontainers (PostgreSQL, RabbitMQ) và trình điều khiển giả; e2e hiện có với Docker thật |
| Ràng buộc | Một bản `runtime-api` (ADR-0002); giờ Việt Nam là UTC+7 cố định, không có giờ mùa hè |

## 3. Kiểm tra theo hiến pháp

| Nguyên tắc | Đạt | Ghi chú |
|---|---|---|
| I. Yêu cầu dẫn từ tài liệu đã duyệt; không còn điểm chưa làm rõ | Có | Ba điểm đã làm rõ ngày 12/12/2026 (spec mục 8) |
| II. Hợp đồng: không đổi, hoặc thay đổi được tách thành pull request riêng | Có | Mọi operation, mã lỗi, sự kiện đã có trong `contracts/` |
| III. Mỗi `AC-*`, `BR-*` được hiện thực có kiểm thử mang mã | Có | Mục 8 |
| IV. Chỉ sửa mã trong module; phụ thuộc module khác được ghi ở mục 7 | Có | Chỉ `services/runtime` và tài liệu M1 |
| V. Bí mật, log, migration, metric theo quy định | Có | Migration mới, không sửa `0001` |

## 4. Cấu trúc mã

```text
services/runtime/
├── internal/capacity/                  Mới: tính toán thuần, không truy cập CSDL
│   ├── capacity.go                     Chi phí phiên và chỗ; dòng thời gian đặt trước; quyết định cấp phiên
│   ├── windows.go                      Tìm khung giờ còn chỗ
│   ├── clock.go                        Tuần, tháng theo giờ Việt Nam; làm tròn chỗ × giờ
│   └── *_test.go
├── internal/settings/settings.go       Mới: tham số nghiệp vụ với giá trị mặc định của CR-DOC-01 mục 5.6 (#20 thay nguồn)
├── internal/store/
│   ├── migrations/0002_*.sql           Bảng quota_accounts, usage_ledger, reservations, crucible_inbox(_sequence); cột mới của sessions
│   ├── quota.go                        Tài khoản hạn mức, sổ giờ máy
│   ├── reservations.go                 Đặt trước
│   └── inbox.go                        Loại trùng, thứ tự sự kiện
├── internal/quota/quota.go             Mới: quy tắc BR-M1.2, BR-M1.18, BR-M1.19, BR-M1.21; operation hạn mức
├── internal/reservation/reservation.go Mới: BR-M1.7, BR-M1.20, BR-M1.28, BR-M1.32; sức chứa, khung giờ
├── internal/session/
│   ├── service.go                      Create kiểm tra hạn mức, không dựng ngay; ghi sổ khi kết thúc
│   └── queue.go                        Mới: vòng xếp hàng, QUEUE_TIMEOUT, vị trí hàng đợi
├── internal/events/consumer.go         Mới: hàng đợi runtime.events, thử lại, DLQ
├── internal/driver/driver.go           Thêm MemoryTotal, Pull
├── internal/driver/docker/docker.go    Hiện thực MemoryTotal (Info), Pull
├── internal/driver/fake/fake.go        Mới: trình điều khiển giả cho kiểm thử tích hợp hàng đợi
├── internal/httpapi/server.go          Mười operation; quyền theo FR-021
├── internal/config/config.go           LAB_RESERVED_MEMORY
└── cmd/runtime-api/main.go             Ghép các thành phần mới
docs/modules/m1-runtime.md              BR-M1.6, mục 5.1, 5.2 theo điểm đã làm rõ; mục 7 cột mới
```

## 5. Lựa chọn kỹ thuật

### 5.1. Chi phí và sức chứa

- Đơn vị tính là byte. `cost(profile, network) = mem(profile) + overhead + (mirror ? 32 MiB + overhead : 0)`, với
  `mirror` chỉ tính khi `MIRROR_CONTAINER` khác rỗng. `slotCost(profile) = cost(profile, mirror)`.
- Chi phí của phiên được chốt vào cột `sessions.capacity_bytes` lúc cấp, để tham số đổi sau không làm lệch số đã dùng.
- Đặt trước giữ `slots × slotCost` byte trong khung `[startsAt − leadMinutes, min(endsAt, closedAt))`. Phần chưa dùng của
  một đặt trước tại thời điểm `t` = `(slots − slotsInUse) × slotCost`; với khung trong tương lai `slotsInUse` = 0.
- Phiên được cấp vào chỗ đặt trước có `sessions.reserved_slot = true`; `slotsInUse` đếm các phiên chưa kết thúc mang cờ
  này. Phiên dùng chỗ đặt trước không cộng vào phần dùng chung cho tới `endsAt`.
- Lượng lớn nhất của một tổng theo thời gian trong khoảng `[a, b)` được tính bằng quét các mốc đầu, cuối (O(n log n)).

### 5.2. Vòng xếp hàng

- Chạy trong goroutine của `Service.Run`; được đánh thức qua kênh có bộ đệm 1 khi tạo phiên và khi phiên kết thúc, và
  bằng bộ hẹn giờ 5 giây.
- Một lượt: mở transaction, lấy `pg_advisory_xact_lock` của khóa sức chứa, đọc phiên chưa kết thúc và đặt trước có khung
  giữ chỗ chồng lấn `[now, now + maxTTL]`, đọc bộ nhớ của máy phiên đã lưu, quyết định bằng `capacity.Admit`, chuyển các
  phiên được cấp sang `PROVISIONING` (ghi `admitted_at`, `capacity_bytes`, `reserved_slot`), commit, rồi mới bắt đầu dựng.
  `provision` nhận phiên ở `PROVISIONING` thay vì tự chuyển từ `PENDING`.
- Phiên `PENDING` quá hạn chuyển `FAILED` trong cùng lượt.
- `queuePosition` tính khi đọc phiên bằng cùng thứ tự sắp xếp, không lưu.
- Bộ nhớ của máy phiên đọc bằng `docker info` lúc khởi động và mỗi 10 giây; lỗi thì giữ giá trị trước.

### 5.3. Khóa đồng thời

Cấp phiên và ghi đặt trước cùng lấy `pg_advisory_xact_lock(<hằng số sức chứa>)`. Khóa dòng `FOR UPDATE` của CR-MOD-M1
mục 5.1 không chặn được đặt trước mới chưa có dòng (bản ghi ảo), nên mục 5.1 được sửa theo khóa này. Hạn mức khóa dòng
tài khoản gốc bằng `FOR UPDATE` như BR-M1.18 đã ghi.

### 5.4. Hạn mức

- `quota_accounts.ref` là khóa chính; `parent_ref` tham chiếu chính bảng. Tài khoản gốc của một tài khoản là cha của nó
  nếu có, nếu không là chính nó (hai cấp, theo R05).
- Kiểm tra khi tạo phiên chạy trong transaction tạo phiên: tạo tài khoản nếu chưa có, khóa tài khoản gốc, đếm phiên chưa
  kết thúc và cộng sổ của tuần.
- Sổ được ghi bằng một hàm của tầng lưu trữ gọi trong mọi transaction chuyển phiên sang pha kết thúc; ràng buộc duy nhất
  trên `usage_ledger.session_id` bảo đảm mỗi phiên một dòng.

### 5.5. Đặt trước

- `slot_hours` lưu số chỗ × giờ đang tính, `budget_month` là ngày đầu tháng giờ Việt Nam của `startsAt`. Ngân sách đã
  dùng của tháng = tổng `slot_hours` của đặt trước thuộc tài khoản gốc trong tháng, trừ đặt trước hủy trước `startsAt`.
- Đổi số chỗ sau `startsAt`: `slot_hours` = lớn hơn giữa giá trị cũ và giá trị mới (giảm không hoàn lại, tăng tính thêm).
- `learning.exam.closed` đặt `closed_at`; khung giữ chỗ kết thúc tại đó, `slot_hours` giữ nguyên.
- Chỉ mục duy nhất có điều kiện trên `reservation_ref` với dòng chưa hủy.

### 5.6. Nhận sự kiện

- Hàng đợi quorum `runtime.events` gắn `content.lab.published`, `learning.exam.closed`; hàng đợi `runtime.events.dlq`.
- Xử lý thành công: ghi `crucible_inbox` và `crucible_inbox_sequence` trong cùng transaction rồi `ack`.
- Lỗi: giữ tin, chờ theo số lần đã thử lại 1, 5, 30, 120, 600 giây rồi phát lại tin vào hàng đợi kèm header
  `x-crucible-retry` và xác nhận tin cũ; lần thứ 6 thì `nack` không giao lại để tin sang DLQ qua
  `x-dead-letter-exchange`. `prefetch` 16 để tin lỗi không chặn tin khác. (Kế hoạch ban đầu dùng `x-delivery-count`, nhưng
  hàng đợi quorum của RabbitMQ 4 không tăng giá trị này khi `nack` kèm giao lại; xem tasks.md mục Kết quả.)
- Kéo image chạy trong goroutine riêng, tối đa 2 image cùng lúc; lỗi chỉ ghi nhật ký (sự kiện đã xử lý xong).

### 5.7. Tham số

`settings.Source` có `Get(ctx) Values`; bản hiện tại trả giá trị mặc định. #20 thay bằng bản đọc bảng `settings`.

## 6. Dữ liệu

```sql
ALTER TABLE sessions ADD COLUMN admitted_at timestamptz,
                     ADD COLUMN capacity_bytes bigint NOT NULL DEFAULT 0,
                     ADD COLUMN reserved_slot boolean NOT NULL DEFAULT false;

CREATE TABLE quota_accounts (ref text PRIMARY KEY, parent_ref text REFERENCES quota_accounts (ref),
    weekly_minutes int NOT NULL, max_concurrent_sessions int NOT NULL, monthly_reservation_slot_hours int,
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE usage_ledger (id bigserial PRIMARY KEY, quota_account_ref text NOT NULL REFERENCES quota_accounts (ref),
    session_id uuid NOT NULL UNIQUE REFERENCES sessions (id), week_start date NOT NULL, minutes int NOT NULL,
    priority text NOT NULL, created_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE reservations (id uuid PRIMARY KEY, reservation_ref text NOT NULL,
    quota_account_ref text NOT NULL REFERENCES quota_accounts (ref), root_ref text NOT NULL REFERENCES quota_accounts (ref),
    profile text NOT NULL, slots int NOT NULL, slot_cost_bytes bigint NOT NULL, starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL, slot_hours numeric NOT NULL, budget_month date NOT NULL,
    prepull_images text[] NOT NULL, capabilities text[] NOT NULL DEFAULT '{}',
    cancelled_at timestamptz, closed_at timestamptz, created_at timestamptz NOT NULL DEFAULT now());
CREATE UNIQUE INDEX reservations_ref_open ON reservations (reservation_ref) WHERE cancelled_at IS NULL;

CREATE TABLE crucible_inbox (event_id uuid PRIMARY KEY, processed_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE crucible_inbox_sequence (subject text PRIMARY KEY, last_sequence bigint NOT NULL);
```

`slot_cost_bytes` được chốt lúc tạo đặt trước, như `capacity_bytes` của phiên. `root_ref` chốt tài khoản gốc lúc tạo đặt
trước, nên tài khoản con đổi cha sau đó không làm đổi ngân sách của đặt trước đã tạo. Hai bảng `inbox` cùng cấu trúc với
thư viện dùng chung của M2, M3.

## 7. Ảnh hưởng tới module khác

| Module | Ảnh hưởng |
|---|---|
| M2 | Phiên có thể ở `PENDING` lâu hơn và kết thúc với `QUEUE_TIMEOUT`, `QUOTA_EXHAUSTED` (đều đã có trong hợp đồng) |
| M3 | Dùng được các operation đặt trước, sức chứa, hạn mức cho #45 và BR-M3.26 |

## 8. Kiểm thử

| Mã | Kiểm thử |
|---|---|
| BR-M1.4, BR-M1.5, AC-R2.1 | Đơn vị `capacity.Admit`: thứ tự, chặn cùng và thấp ưu tiên, không dừng phiên đang chạy; tích hợp: vị trí hàng đợi |
| BR-M1.6, AC-R2.2, AC-L2.13 | Đơn vị: phiên thi vào chỗ đặt trước, vượt chỗ thì dùng phần chung, nhìn trước theo `ttlMinutes`; tích hợp kịch bản US3.2–US3.4 |
| BR-M1.7, AC-L2.1 | Đơn vị dòng thời gian; tích hợp: 409 kèm `capacity`, 20 yêu cầu đồng thời (SC-003) |
| BR-M1.8, AC-R2.3 | Tích hợp với đồng hồ giả: `QUEUE_TIMEOUT` và sự kiện |
| BR-M1.2, BR-M1.19, AC-R2.4, AC-R2.6 | Tích hợp: 402 theo giờ máy, theo phiên đồng thời của tài khoản và của tài khoản gốc; phiên `EXAM` không bị chặn bởi giờ máy |
| BR-M1.3, AC-R2.5 | Đơn vị làm tròn phút, tuần giờ Việt Nam; tích hợp: một dòng sổ cho mỗi cách kết thúc |
| BR-M1.18, AC-R2.6 | Tích hợp: hai yêu cầu đồng thời chia vượt trần, đúng một thành công; giảm trần dưới phần đã chia bị từ chối |
| BR-M1.20, AC-R2.7 | Đơn vị làm tròn nửa giờ, tháng giờ Việt Nam; tích hợp: 402, hoàn lại khi hủy trước giờ, không hoàn khi kỳ thi đóng |
| BR-M1.21, AC-R2.8 | Tích hợp: quyền ghi theo scope và vai trò; tạo tài khoản cha với giá trị mặc định |
| BR-M1.28 | Tích hợp: tăng vượt sức chứa, vượt ngân sách, giảm dưới số chỗ đang dùng, giảm trước giờ hoàn lại |
| BR-M1.32 | Tích hợp: đổi sau mốc giữ chỗ, dời chồng lấn chính nó, dời sang tháng khác |
| FR-016, FR-017 | Đơn vị `windows.go`: mốc 30 phút, giờ hằng ngày, 14 ngày, `limit` |
| FR-019, FR-020 | Tích hợp với RabbitMQ: sự kiện trùng, sự kiện cũ, thử lại rồi DLQ (rút ngắn khoảng chờ trong kiểm thử), kéo image bằng trình điều khiển giả |
| SC-002, SC-004 | Tích hợp: 50 phiên đồng thời; đo vòng xếp hàng với 200 phiên |

## 9. Rủi ro

| Rủi ro | Xử lý |
|---|---|
| Ước lượng chi phí sandbox sai làm máy phiên hết bộ nhớ thật | Giá trị cấu hình được; S5 đo lại; `LAB_RESERVED_MEMORY` để dư |
| Vòng xếp hàng giữ khóa sức chứa lâu | Chỉ đọc và ghi CSDL trong transaction, dựng môi trường sau commit |
| Thử lại giữ tin chưa xác nhận tới 10 phút | `prefetch` 16; hàng đợi quorum giao lại khi kết nối đứt |
