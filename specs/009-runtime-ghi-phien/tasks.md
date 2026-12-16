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
- [ ] T012 Đo SC-005 trên `cr-lab`; triển khai lên `cr-server`, xem bản ghi qua đường dẫn của `getRecording`
