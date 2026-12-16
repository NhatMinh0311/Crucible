# Danh sách việc: Hàng đợi, hạn mức giờ máy và đặt trước tài nguyên

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/006-runtime-hang-doi-han-muc/spec.md` |
| Kế hoạch | `specs/006-runtime-hang-doi-han-muc/plan.md` |

## Giai đoạn 1: Chuẩn bị

- [x] T001 Migration `0002_queue_quota_reservations` theo plan mục 6, bản `down` tương ứng — Kiểm chứng: `store_test.go` chạy migration lên, xuống, lên
- [x] T002 [P] Gói `internal/settings` với giá trị mặc định của CR-DOC-01 mục 5.6 — Kiểm chứng: kiểm thử đơn vị so giá trị
- [x] T003 [P] `LAB_RESERVED_MEMORY` trong `internal/config/config.go` — Kiểm chứng: `TestParseBytes`, mặc định `2GiB`
- [x] T004 [P] `MemoryTotal`, `Pull` trong `driver.Driver` và trình điều khiển `docker`; trình điều khiển giả `internal/driver/fake` — Kiểm chứng: kiểm thử trình điều khiển đọc được bộ nhớ, kéo được image nhỏ

## Giai đoạn 2: Nền tảng tính toán

- [x] T005 [P] Kiểm thử `capacity`: chi phí phiên và chỗ, tuần và tháng giờ Việt Nam, làm tròn phút và nửa giờ (BR-M1.3, BR-M1.20) — Kiểm chứng: thất bại trước khi hiện thực
- [x] T006 Hiện thực `capacity/clock.go` và phần chi phí của `capacity.go` — Kiểm chứng: T005 đạt
- [x] T007 [P] Kiểm thử dòng thời gian đặt trước và `Admit` (BR-M1.4–BR-M1.7, AC-L2.13, nhìn trước theo `ttlMinutes`) — Kiểm chứng: thất bại trước khi hiện thực
- [x] T008 Hiện thực dòng thời gian và `Admit` — Kiểm chứng: T007 đạt
- [x] T009 [P] Kiểm thử `windows.go` (FR-017) — Kiểm chứng: thất bại trước khi hiện thực
- [x] T010 Hiện thực `windows.go` — Kiểm chứng: T009 đạt

## Giai đoạn 3: US1 — Hàng đợi (P1)

- [x] T011 [US1] Kiểm thử tích hợp US1.1–US1.4 với trình điều khiển giả và đồng hồ giả — Kiểm chứng: thất bại trước khi hiện thực
- [x] T012 [US1] Vòng xếp hàng `session/queue.go`; `Create` không dựng ngay; `provision` nhận phiên `PROVISIONING`; đọc bộ nhớ máy phiên mỗi 10 giây — Kiểm chứng: T011 đạt; e2e hiện có đạt
- [x] T013 [US1] `queuePosition` trong `getSession` — Kiểm chứng: ca US1.1

## Giai đoạn 4: US2 — Hạn mức và sổ giờ máy (P1)

- [x] T014 [US2] Kiểm thử tích hợp US2.1–US2.5 (BR-M1.2, BR-M1.3, BR-M1.19) — Kiểm chứng: thất bại trước khi hiện thực
- [x] T015 [US2] `store/quota.go`; kiểm tra hạn mức trong `Create`; ghi sổ ở mọi chuyển sang pha kết thúc — Kiểm chứng: T014 đạt

## Giai đoạn 5: US4 — Hạn mức phân cấp (P2)

- [x] T016 [US4] Kiểm thử tích hợp US4.1–US4.5 qua HTTP (BR-M1.18, BR-M1.21) — Kiểm chứng: thất bại trước khi hiện thực
- [x] T017 [US4] Gói `quota`, ba operation hạn mức, quyền theo FR-021 — Kiểm chứng: T016 đạt

## Giai đoạn 6: US3 — Đặt trước (P1)

- [x] T018 [US3] Kiểm thử tích hợp US3.1–US3.7, US3.9 qua HTTP và SC-003 — Kiểm chứng: thất bại trước khi hiện thực
- [x] T019 [US3] `store/reservations.go`, gói `reservation`, sáu operation đặt trước và sức chứa — Kiểm chứng: T018 đạt
- [x] T020 [US3] Vòng xếp hàng dùng đặt trước (US3.2–US3.4) — Kiểm chứng: ca tương ứng của T018 đạt

## Giai đoạn 7: US5 — Nhận sự kiện và kéo sẵn image (P2)

- [x] T021 [US5] Kiểm thử tích hợp với RabbitMQ: `content.lab.published`, `learning.exam.closed` (US3.8), trùng, cũ, thử lại rồi DLQ — Kiểm chứng: thất bại trước khi hiện thực
- [x] T022 [US5] `events/consumer.go`, `store/inbox.go`, xử lý hai sự kiện; kéo `warmImages` khi tạo đặt trước — Kiểm chứng: T021 đạt

## Giai đoạn 8: Hoàn thiện

- [x] T023 SC-002, SC-004: 50 phiên đồng thời, vòng xếp hàng 200 phiên — Kiểm chứng: đạt
- [x] T024 Cập nhật CR-MOD-M1: BR-M1.6 và mục 5.1, 5.2 theo spec mục 8 và plan mục 5.3; mục 7 cột mới; mục 12 `LAB_RESERVED_MEMORY` — Kiểm chứng: đối chiếu với mã
- [x] T025 Chạy toàn bộ kiểm thử của module, `gofmt`, `go vet`, `staticcheck`; kiểm thử hợp đồng — Kiểm chứng: đạt, ghi kết quả vào mục Kết quả

## Kết quả

Kiểm tra ngày 12/12/2026 trên máy phát triển (Docker 29.10.1, `runc`), theo CONTRIBUTING mục 2.4: `gofmt`, `go vet`,
`staticcheck` 0.8.2 không báo lỗi; `go test -race -count=1 ./...` đạt toàn bộ 11 gói có kiểm thử, gồm e2e với Docker thật.

| Tiêu chí | Kết quả |
|---|---|
| SC-001 | Mỗi `AC-*`, `BR-*` ở spec có kiểm thử mang mã trong `capacity`, `session`, `apitest`, `events` |
| SC-002 | 50 yêu cầu tạo phiên chạy chồng với vòng xếp hàng: đúng 10 phiên được cấp, 40 phiên chờ, tổng chi phí không vượt sức chứa |
| SC-003 | 20 yêu cầu đặt trước đồng thời 1 chỗ với giới hạn 8 chỗ: đúng 8 thành công |
| SC-004 | Lượt xếp hàng chậm nhất với 200 phiên chờ: khoảng 3 ms |
| SC-005 | Mười operation hạn mức, đặt trước, sức chứa đã hiện thực; kiểm thử API đi qua bộ kiểm tra yêu cầu theo `contracts/runtime-api.yaml` |

Sai khác so với kế hoạch:

- Hàng đợi quorum của RabbitMQ 4.3 không tăng `x-delivery-count` khi tin được `nack` kèm giao lại, nên số lần thử lại
  luôn đọc là 0 và tin không bao giờ sang DLQ. Bộ nhận tự đếm bằng header `x-crucible-retry` khi phát lại tin (plan mục
  5.6, CR-MOD-M1 mục 8).
- `getCapacity.availableSlots` ban đầu được hiện thực là số chỗ còn đặt trước được (đã nhân `maxCapacityRatio`), lệch với
  CR-MOD-M1 mục 5.1 đã duyệt ("sức chứa trừ chỗ đặt trước chồng lấn") mà M3 dùng để cảnh báo tải luyện tập (PR #61). Đã
  sửa theo tài liệu: `availableSlots` = `totalSlots` − `reservedSlots`.
- Kiểm thử e2e trước đây dùng `getCapacity` làm ví dụ operation trả 501; nay dùng `listSettings` (#20).
- FR-010 được viết lại theo cách hiện thực: scope `runtime.quota.write` không ghi tài khoản đang có tài khoản con, và tài
  khoản cha phải là tài khoản gốc.
- Chưa kiểm chứng trên `cr-lab`: phần này không phụ thuộc runtime của container; bộ nhớ của máy phiên đọc từ
  `docker info` qua cùng kết nối SSH đã kiểm chứng ở #13.
