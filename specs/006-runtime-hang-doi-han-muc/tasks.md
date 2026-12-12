# Danh sách việc: Hàng đợi, hạn mức giờ máy và đặt trước tài nguyên

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `specs/006-runtime-hang-doi-han-muc/spec.md` |
| Kế hoạch | `specs/006-runtime-hang-doi-han-muc/plan.md` |

## Giai đoạn 1: Chuẩn bị

- [ ] T001 Migration `0002_queue_quota_reservations` theo plan mục 6, bản `down` tương ứng — Kiểm chứng: `store_test.go` chạy migration lên, xuống, lên
- [ ] T002 [P] Gói `internal/settings` với giá trị mặc định của CR-DOC-01 mục 5.6 — Kiểm chứng: kiểm thử đơn vị so giá trị
- [ ] T003 [P] `LAB_RESERVED_MEMORY` trong `internal/config/config.go` — Kiểm chứng: `TestParseBytes`, mặc định `2GiB`
- [ ] T004 [P] `MemoryTotal`, `Pull` trong `driver.Driver` và trình điều khiển `docker`; trình điều khiển giả `internal/driver/fake` — Kiểm chứng: kiểm thử trình điều khiển đọc được bộ nhớ, kéo được image nhỏ

## Giai đoạn 2: Nền tảng tính toán

- [ ] T005 [P] Kiểm thử `capacity`: chi phí phiên và chỗ, tuần và tháng giờ Việt Nam, làm tròn phút và nửa giờ (BR-M1.3, BR-M1.20) — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T006 Hiện thực `capacity/clock.go` và phần chi phí của `capacity.go` — Kiểm chứng: T005 đạt
- [ ] T007 [P] Kiểm thử dòng thời gian đặt trước và `Admit` (BR-M1.4–BR-M1.7, AC-L2.13, nhìn trước theo `ttlMinutes`) — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T008 Hiện thực dòng thời gian và `Admit` — Kiểm chứng: T007 đạt
- [ ] T009 [P] Kiểm thử `windows.go` (FR-017) — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T010 Hiện thực `windows.go` — Kiểm chứng: T009 đạt

## Giai đoạn 3: US1 — Hàng đợi (P1)

- [ ] T011 [US1] Kiểm thử tích hợp US1.1–US1.4 với trình điều khiển giả và đồng hồ giả — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T012 [US1] Vòng xếp hàng `session/queue.go`; `Create` không dựng ngay; `provision` nhận phiên `PROVISIONING`; đọc bộ nhớ máy phiên mỗi 10 giây — Kiểm chứng: T011 đạt; e2e hiện có đạt
- [ ] T013 [US1] `queuePosition` trong `getSession` — Kiểm chứng: ca US1.1

## Giai đoạn 4: US2 — Hạn mức và sổ giờ máy (P1)

- [ ] T014 [US2] Kiểm thử tích hợp US2.1–US2.5 (BR-M1.2, BR-M1.3, BR-M1.19) — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T015 [US2] `store/quota.go`; kiểm tra hạn mức trong `Create`; ghi sổ ở mọi chuyển sang pha kết thúc — Kiểm chứng: T014 đạt

## Giai đoạn 5: US4 — Hạn mức phân cấp (P2)

- [ ] T016 [US4] Kiểm thử tích hợp US4.1–US4.5 qua HTTP (BR-M1.18, BR-M1.21) — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T017 [US4] Gói `quota`, ba operation hạn mức, quyền theo FR-021 — Kiểm chứng: T016 đạt

## Giai đoạn 6: US3 — Đặt trước (P1)

- [ ] T018 [US3] Kiểm thử tích hợp US3.1–US3.7, US3.9 qua HTTP và SC-003 — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T019 [US3] `store/reservations.go`, gói `reservation`, sáu operation đặt trước và sức chứa — Kiểm chứng: T018 đạt
- [ ] T020 [US3] Vòng xếp hàng dùng đặt trước (US3.2–US3.4) — Kiểm chứng: ca tương ứng của T018 đạt

## Giai đoạn 7: US5 — Nhận sự kiện và kéo sẵn image (P2)

- [ ] T021 [US5] Kiểm thử tích hợp với RabbitMQ: `content.lab.published`, `learning.exam.closed` (US3.8), trùng, cũ, thử lại rồi DLQ — Kiểm chứng: thất bại trước khi hiện thực
- [ ] T022 [US5] `events/consumer.go`, `store/inbox.go`, xử lý hai sự kiện; kéo `warmImages` khi tạo đặt trước — Kiểm chứng: T021 đạt

## Giai đoạn 8: Hoàn thiện

- [ ] T023 SC-002, SC-004: 50 phiên đồng thời, vòng xếp hàng 200 phiên — Kiểm chứng: đạt
- [ ] T024 Cập nhật CR-MOD-M1: BR-M1.6 và mục 5.1, 5.2 theo spec mục 8 và plan mục 5.3; mục 7 cột mới; mục 12 `LAB_RESERVED_MEMORY` — Kiểm chứng: đối chiếu với mã
- [ ] T025 Chạy toàn bộ kiểm thử của module, `gofmt`, `go vet`, `staticcheck`; kiểm thử hợp đồng — Kiểm chứng: đạt, ghi kết quả vào mục Kết quả
