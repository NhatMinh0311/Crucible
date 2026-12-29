# Đặc tả tính năng: Tín hiệu gian lận, biên bản, công bố điểm, phúc khảo và bảng điểm

| Thuộc tính | Giá trị |
|---|---|
| Nhánh | `feat/m3-gian-lan-bang-diem` |
| Ngày tạo | 29/12/2026 |
| Trạng thái | Đã duyệt |
| Issue | #48 |
| Tài liệu tham chiếu | `CR-DOC-01` (`L09`–`L14`, `AC-L3.1`–`AC-L3.5`), `CR-DOC-10` (`UC06`, `UC16`–`UC18`), `CR-DOC-11` (`SCR-14`, `SCR-29`, `SCR-30`), `CR-MOD-M3` (`BR-M3.19`–`BR-M3.22`), `contracts/content-api.yaml` (`adjustScore`), `contracts/events.asyncapi.yaml` (`runtime.terminal.connected`, `runtime.terminal.input-line`) |

## 1. Mục tiêu

Hoàn thiện khối chức năng cuối cùng của Module M3:
1. **Phát hiện tín hiệu gian lận bất đồng bộ (`BR-M3.19`, `AC-L3.1`):** lắng nghe `runtime.terminal.connected` (`DUAL_IP`) và `runtime.terminal.input-line` (`VARIANT_LEAK`, `LARGE_PASTE`, `COMMAND_SIMILARITY`) trên hàng đợi `learning.runtime-events`; cập nhật số tín hiệu thực trên bảng giám sát `SCR-27`.
2. **Biên bản xử lý gian lận (`BR-M3.20`, `BR-M3.21`, `AC-L3.2`, `AC-L3.4`, `SCR-29`):** trợ giảng đề xuất biên bản (`PROPOSED`); giảng viên phụ trách quyết định (`DECIDED`: `DISMISSED`, `WARNED`, `VOIDED` kèm lý do bắt buộc). Khi `VOIDED`, lưu `previous_score`, gọi `AttemptsApi.adjustScore(score = 0)` sang M2, cập nhật `final_score = 0`, gửi thông báo + email cho sinh viên; sinh viên bị `VOIDED` vẫn có quyền gửi phúc khảo.
3. **Công bố điểm kỳ thi (`L14`, `BR-M3.11`):** giảng viên phụ trách công bố điểm (`POST /v1/exams/{examId}/publish`) chuyển `ENDED -> PUBLISHED`, ghi `published_at`, mở quyền sinh viên xem điểm/bản ghi và gửi phúc khảo, gửi thông báo + email `EXAM_GRADES_PUBLISHED` cho toàn bộ sinh viên trong lớp.
4. **Phúc khảo (`BR-M3.21`, `BR-M3.22`, `AC-L3.3`, `AC-L3.5`, `SCR-14`, `SCR-30`):** sinh viên gửi tối đa 1 yêu cầu phúc khảo trong thời hạn `published_at + regrade_window_days` khi kỳ thi ở trạng thái `PUBLISHED` (vi phạm trả `409 REGRADE_NOT_ALLOWED`); trợ giảng góp ý (`TA_COMMENTED`); giảng viên phụ trách quyết định giữ (`REJECTED`) hoặc sửa điểm (`APPROVED` kèm `newScore`, gọi `adjustScore` sang M2, lưu vết `old_score`, `new_score`, `resolved_by`, `resolved_at`, thông báo + email `REGRADE_DECIDED`).
5. **Bảng điểm tổng hợp và xuất CSV (`L10`, `SCR-30`):** tổng hợp điểm bài tập (điểm cao nhất mỗi bài) và điểm kỳ thi của toàn bộ sinh viên trong lớp, hỗ trợ xuất tệp CSV UTF-8 BOM.

## 2. Tiêu chí chấp nhận

- `AC-L3.1` (`BR-M3.19`): Sinh viên nhập dòng lệnh chứa giá trị tham số biến thể của sinh viên khác trong cùng kỳ thi tạo tín hiệu `VARIANT_LEAK` kèm bằng chứng; dán khối lớn tạo `LARGE_PASTE`; chuỗi lệnh tương đồng tạo `COMMAND_SIMILARITY`; kết nối tương tác từ hai IP khác nhau tạo `DUAL_IP`.
- `AC-L3.2` (`BR-M3.20`): Tín hiệu không tự trừ điểm; lập biên bản `VOIDED` đặt điểm về 0 qua `adjustScore`, lưu `previous_score`, gửi thông báo + email cho sinh viên.
- `AC-L3.3` (`BR-M3.21`): Sửa điểm khi giải quyết phúc khảo hoặc `VOIDED` lưu đầy đủ vết kiểm toán (`old_score`, `new_score`, người quyết định, thời điểm, lý do) và gọi `adjustScore` sang M2.
- `AC-L3.4` (`BR-M3.20`): Trợ giảng đề xuất biên bản (`PROPOSED`), không tự ra kết luận cuối (`403 FORBIDDEN`); giảng viên phụ trách ra kết luận cuối.
- `AC-L3.5` (`BR-M3.22`): Gửi phúc khảo trước khi `PUBLISHED`, sau khi hết hạn `published_at + regrade_window_days` hoặc gửi lần 2 đều bị từ chối `409 REGRADE_NOT_ALLOWED`; sinh viên bị `VOIDED` vẫn gửi được phúc khảo hợp lệ.

## 3. Điểm cần làm rõ

Toàn bộ lược đồ bảng, quy tắc nghiệp vụ `BR-M3.19`–`BR-M3.22`, mã lỗi `409 REGRADE_NOT_ALLOWED` và hợp đồng `adjustScore` đã chốt trong `CR-MOD-M3` và `contracts/`; không còn điểm mờ.
