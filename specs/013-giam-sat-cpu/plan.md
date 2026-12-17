# Kế hoạch: Giám sát dùng CPU bất thường

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `spec.md` |
| Trạng thái | Đã duyệt (17/12/2026) |
| Phụ thuộc | #91 (tham số `cpuAbuse.*`), #92 (khung `warning-cleared`) |

## 1. Số đo

| Thành phần | Thiết kế |
|---|---|
| `driver.Driver` | `MemoryUsage` thay bằng `Stats(ctx, handle)` trả bộ nhớ đang dùng và tổng thời gian CPU (ns) trong một lần gọi `ContainerStats` |
| Lấy mẫu | `sampleMemory` thành `sampleResources`: mỗi 15 giây, mỗi phiên `READY`, `EXPIRING`; giữ bộ nhớ cao nhất như cũ |
| Chuỗi mẫu CPU | Trong bộ nhớ của `session.Service`, mỗi phiên một dãy (thời điểm, tổng CPU) đủ dài cho cửa sổ lớn nhất (60 phút); trung bình trong khoảng [t − w, t] = (CPU(t) − CPU(t − w)) / (w × số CPU của mức tài nguyên) |
| Khởi động lại | Chuỗi mẫu và trạng thái cảnh báo nằm trong bộ nhớ: sau khi `runtime-api` khởi động lại, phiên được xét lại khi đủ một cửa sổ mới; cảnh báo đang chờ không tiếp tục |

## 2. Quy tắc

| Phiên | Xử lý |
|---|---|
| `LAB_CI`, `cpuIntensive` | Không xét (BR-M1.22, AC-R5.4) |
| `PRACTICE` | Vượt ngưỡng: ghi `resource_violations` (`WARNED`), sự kiện `resource-alert` (`WARNED`) trong cùng transaction, khung `warning` `CPU_ABUSE`; tới `terminateAt` xét trung bình `cpuAbuse.graceMinutes`: vẫn vượt thì `Terminate(RESOURCE_ABUSE)` và cập nhật dòng thành `TERMINATED`; không thì khung `warning-cleared`, xét lại sau một cửa sổ mới |
| `EXAM` | Vượt ngưỡng: `resource_violations` (`REPORTED`), sự kiện `resource-alert` (`REPORTED`), tối đa một lần mỗi 10 phút |
| `IDLE` | Học viên thao tác lại sau cảnh báo: khung `warning-cleared` `IDLE`, xóa `idle_warned_at` |

## 3. Dữ liệu và API

- Migration `0008_resource_violations`: `id` uuid, `session_id`, `owner_user_id`, `priority`, `detected_at`, `cpu_ratio`,
  `action`; chỉ mục (`detected_at` giảm dần), (`owner_user_id`, `detected_at` giảm dần).
- `listResourceViolations`: chỉ `ADMIN`; lọc `ownerUserId`, `since`; `limit` mặc định theo hợp đồng.
- Chỉ số: `crucible_session_cpu_ratio{priority}` (histogram, mỗi khoảng 15 giây), `crucible_resource_violations_total{priority,action}`.

## 4. Kiểm thử

| Kiểm thử | Nội dung |
|---|---|
| `session` với trình điều khiển giả đặt được CPU | AC-R5.1 cảnh báo rồi kết thúc; gỡ cảnh báo khi giảm và không xét lại trước một cửa sổ mới; AC-R5.2 phiên thi chỉ báo, tối đa một lần mỗi 10 phút; AC-R5.4 `cpuIntensive`, `LAB_CI` không xét; chưa đủ một cửa sổ dữ liệu thì chưa xét; khung `warning-cleared` `IDLE` |
| `apitest` | AC-R5.3 `listResourceViolations`: chỉ ADMIN, lọc theo người dùng, mới nhất trước |
| Trình điều khiển Docker | `Stats` đọc được CPU tăng khi chạy tiến trình nặng (runc trên CI, runsc trên `cr-lab`) |
| Môi trường chuẩn | SC-002: đặt `cpuAbuse.windowMinutes` = 5, `graceMinutes` = 1, chạy `yes > /dev/null` trong phiên luyện tập, kiểm cảnh báo rồi `RESOURCE_ABUSE`; bật lại I10 theo hướng dẫn trong spec 010 |
