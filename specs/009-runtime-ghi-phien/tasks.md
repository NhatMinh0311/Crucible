# Danh sách việc: Ghi phiên terminal và dòng lệnh đã nhập

Đặc tả `spec.md`, kế hoạch `plan.md`. Mỗi việc kiểm chứng được bằng lệnh hoặc kiểm thử nêu kèm.

## Giai đoạn 1: Hợp đồng (pull request riêng)

- [x] T001 `runtime-api.yaml`: `downloadRecording`, mô tả `getRecording`, `SettingKey` thêm hai khóa; 1.3.0; sinh lại
  `api.gen.go`; CR-DOC-01 mục 5.6, CR-DOC-03 lịch sử. Kiểm chứng: `redocly lint`, `go generate` không diff sau commit

## Giai đoạn 2: Nền

- [x] T002 Migration `0005_recordings`. Kiểm chứng: kiểm thử store chạy migration lên, xuống
- [x] T003 [P] Gói `recording`: `Objects`, hiện thực `minio-go`, bản trong bộ nhớ. Kiểm chứng: kiểm thử với SeaweedFS
  (Testcontainers)
- [x] T004 [P] Cấu hình `S3_*`, `RECORDING_URL_KEY`, `PUBLIC_BASE_URL`; tham số `recording.*`. Kiểm chứng: `config_test`,
  `settings_test`

## Giai đoạn 3: US1, US2 — ghi và tải bản ghi (P1)

- [x] T005 [US1] `Recorder`: sự kiện `o`, `i`, `r`; UTF-8; đệm, tải phần, thử lại, giới hạn 1 MB mỗi phiên, 64 MB tổng. Kiểm chứng: SC-002
- [x] T006 [US2] `Recorder.Finish`: ghép, CSDL, `runtime.recording.available`; ghép khi khởi động. Kiểm chứng: FR-004,
  FR-005
- [x] T007 [US1] Terminal gọi bộ ghi; `CloseSession` kết thúc bản ghi; dừng có kiểm soát đẩy đệm. Kiểm chứng: e2e SC-001
- [x] T008 [US1] `getRecording`, `downloadRecording`, ký và kiểm tra. Kiểm chứng: SC-003
- [x] T009 [US1] Xóa theo thời hạn mỗi giờ. Kiểm chứng: FR-010

## Giai đoạn 4: US3 — dòng lệnh (P2)

- [x] T010 [US3] Tái dựng dòng lệnh, giới hạn 5/giây, `runtime.terminal.input-line` cho phiên `recordInput`. Kiểm chứng:
  SC-004

## Giai đoạn 5: Triển khai, tài liệu

- [x] T011 `deploy/compose.yaml`, `.env.example`, `deploy.sh` (sinh `RECORDING_URL_KEY`); CR-MOD-M1 mục 6, 7, 10, 12.
  Kiểm chứng: `deploy` CI, `smoke.sh`
- [x] T012 Đo SC-005 trên `cr-lab` (17/12/2026): chương trình đo S3 (20 kết nối terminal đồng thời qua Docker exec trên
  SSH, gVisor, 1000 phím gõ mỗi lượt) thêm `Recorder.Output`, `Recorder.Input` thật (PostgreSQL 18.6, SeaweedFS 4.48) trên
  đường đầu ra và phím gõ. Độ trễ khứ hồi p95 ba lượt: tắt ghi 9,0 / 8,6 / 7,9 ms, bật ghi 7,9 / 10,4 / 8,7 ms (chênh
  lệch nằm trong nhiễu mạng, dao động giữa các lượt tắt ghi đã khoảng 1 ms). Căn cứ kết luận là phép đo trực tiếp: thời
  gian `Recorder.Output` trên đường đầu ra p95 20–22 µs, p99 dưới 50 µs, nhỏ hơn nhiều so với 1 ms; lớn nhất 5–7 ms ở
  sự kiện đầu của mỗi phiên (tạo dòng `recordings`). `Recorder.Input` không đo riêng, cùng đường xử lý với
  `Recorder.Output` và không bị ghìm tốc độ. Đạt SC-005
- [ ] T013 Trên `cr-server`: mở terminal thật, kết thúc phiên, tải bản ghi qua đường dẫn của `getRecording` và phát lại
