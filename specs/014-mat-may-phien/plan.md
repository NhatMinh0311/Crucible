# Kế hoạch: Mất máy phiên, đối soát và dọn tài nguyên mồ côi

| Thuộc tính | Giá trị |
|---|---|
| Đặc tả | `spec.md` |
| Trạng thái | Đã duyệt (17/12/2026) |
| Phụ thuộc | #93 (cùng sửa vòng `Run` của `session`) |

## 1. Theo dõi máy phiên

| Thành phần | Thiết kế |
|---|---|
| Lần phản hồi gần nhất | `RefreshMemory` (10 giây, `docker info`) ghi thời điểm thành công gần nhất; trạng thái `lost` trong `session.Service` |
| Phát hiện mất | Lượt theo dõi thấy quá `LAB_LOST_AFTER` từ lần thành công gần nhất (và đã từng thành công một lần): bật `lost`, gọi `markLost` |
| `markLost` | Mỗi phiên `READY`, `EXPIRING`: transaction chuyển `LOST`, `ended_at` = `lostAt`, ghi sổ giờ máy (`finish`), sự kiện `runtime.session.lost`; đóng terminal. Phiên `PROVISIONING`: hủy lần dựng, `failProvision` với chi tiết mất kết nối |
| Hàng đợi | `Available()` trả 0 khi `lost`, nên `RunQueue` không cấp phiên; tạo phiên vẫn ghi `PENDING` |
| Kết nối lại | Lần đọc thành công khi đang `lost`: tắt `lost`, gọi `recoverLost`: với mỗi phiên `LOST`, `Destroy` môi trường (lỗi thì thử lại ở lượt sau), chuyển `TERMINATED` lý do `NODE_LOST`, phát `runtime.session.terminated`; rồi `Kick` hàng đợi |

## 2. Đối soát định kỳ

`Reconcile` lúc khởi động giữ nguyên. Thêm `ReconcileOrphans` mỗi 60 giây (không chạy khi `lost`):

- `List` tài nguyên mang nhãn của Crucible (container phiên, bộ chuyển tiếp, mạng mồ côi);
- tài nguyên thuộc phiên `PROVISIONING` hoặc phiên được cấp sau lúc liệt kê thì bỏ qua (tránh xóa mạng, bộ chuyển tiếp
  của lần dựng phiên `mirror` đang chạy, xem bình luận ở #23);
- tài nguyên không thuộc phiên chưa kết thúc: `Destroy`, đếm theo loại cho `crucible_orphan_resources`;
- phiên `READY`, `EXPIRING` mà container không còn: `Terminate(ADMIN)` (BR-M1.12).

## 3. Cấu hình, chỉ số

- `LAB_LOST_AFTER` (mặc định `45s`), cộng chu kỳ 10 giây không vượt 60 giây (AC-R4.1).
- `crucible_orphan_resources{kind}`; luật `OrphanResources` trong `deploy/prometheus/alerts.yml` kèm kiểm thử luật.

## 4. Kiểm thử

| Kiểm thử | Nội dung |
|---|---|
| `session` với trình điều khiển giả (`SetMemory` lỗi, `List`, xóa container ngoài) | AC-R4.1, FR-001–FR-005; AC-R4.2, FR-006: mồ côi bị xóa, tài nguyên của phiên đang dựng giữ lại, container bị xóa ngoài làm phiên `TERMINATED` `ADMIN` |
| `promtool test rules` | Cảnh báo tài nguyên mồ côi kêu sau 5 phút |
