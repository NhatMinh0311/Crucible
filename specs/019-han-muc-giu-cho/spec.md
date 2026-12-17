# Đặc tả: Hạn mức giờ máy giữ chỗ cho phiên chưa kết thúc

| Thuộc tính | Giá trị |
|---|---|
| Mã | 019-han-muc-giu-cho |
| Module | M1 (`services/runtime`) |
| Mốc | MC (#113) |
| Trạng thái | Đã duyệt (17/12/2026) |
| Ngày lập | 17/12/2026 |
| Issue | #113 |
| Tài liệu liên quan | CR-DOC-01 AC-R2.4, AC-R2.5, AC-R2.9; CR-MOD-M1 BR-M1.2, BR-M1.3, BR-M1.10, BR-M1.18; `runtime-api` 1.7.0 `createSession`, `extendSession`, `Session.ttlMinutes` |

## 1. Mục tiêu

Tổng giờ máy của một tài khoản hạn mức không vượt trần tuần, kể cả khi nhiều phiên luyện tập chạy cùng lúc hoặc được gia
hạn.

Trước bản này, hạn mức chỉ được so khi tạo phiên với số phút đã ghi sổ, mà sổ chỉ được ghi khi phiên kết thúc; gia hạn
không kiểm hạn mức. Tài khoản lớp còn 10 phút vẫn tạo được tới `maxConcurrentSessions` phiên, mỗi phiên tới 180 phút cộng
gia hạn.

## 2. Phạm vi

| Trong phạm vi | Ngoài phạm vi |
|---|---|
| Phiên `PRACTICE`: giữ chỗ số phút khi tạo phiên, cắt thời hạn và số phút gia hạn | Phiên `EXAM` (không bị kiểm giờ máy, BR-M1.2), `LAB_CI` (chỉ ghi sổ) |
| Ghi sổ không vượt thời hạn cộng gia hạn | Cắt phiên đang chạy khi quản trị viên giảm trần hoặc đổi tài khoản cha |
| `Session.ttlMinutes`, `AdminSession.ttlMinutes` trong kết quả | Hiển thị phần đang giữ trên SCR-41 |

## 3. Yêu cầu chức năng

| Mã | Yêu cầu |
|---|---|
| FR-001 | Phần đã cam kết của tài khoản = số phút đã ghi sổ (mọi ưu tiên) trong tuần chứa thời điểm xét + tổng thời hạn cộng gia hạn của các phiên `PRACTICE` của tài khoản ở pha `PENDING`, `PROVISIONING`, `READY`, `EXPIRING`. Trần là `weeklyMinutes`; với tài khoản gốc là phần chưa chia cho tài khoản con (BR-M1.18) |
| FR-002 | Tạo phiên `PRACTICE`: phần còn lại = trần − phần đã cam kết; dưới 10 phút thì 402 `QUOTA_EXHAUSTED`, nếu không thời hạn được cắt về phần còn lại. Kết quả có `ttlMinutes` đã cắt |
| FR-003 | Gia hạn: kiểm `maxExtensionMinutes` trước (409 `EXTENSION_LIMIT`); phần còn lại dưới 5 phút thì 402 `QUOTA_EXHAUSTED`, nếu không số phút gia hạn được cắt về phần còn lại |
| FR-004 | Số phút ghi sổ của một phiên không vượt thời hạn cộng gia hạn đã cấp |
| FR-005 | Tạo phiên và gia hạn đồng thời trên cùng tài khoản không vượt trần |

## 4. Tiêu chí thành công

| Mã | Tiêu chí |
|---|---|
| SC-001 | Kiểm thử `internal/session` (`TestQuota`, các ca `AC-R2.9`): phiên chưa kết thúc giữ chỗ, thời hạn bị cắt, hết thì 402; phiên kết thúc trả lại phần chưa dùng; gia hạn bị cắt, hết thì 402, 409 xét trước 402; gia hạn đồng thời không vượt trần; tài khoản gốc giữ chỗ trong phần chưa chia; sổ không vượt thời hạn; 8 yêu cầu tạo phiên đồng thời chỉ được đúng số phiên vừa trần |
| SC-002 | Trên môi trường chuẩn: đặt trần 40 phút cho một tài khoản, tạo hai phiên thử 30 phút; phiên thứ hai có `ttlMinutes` 10, phiên thứ ba bị từ chối |

## 5. Điểm đã làm rõ

### Phiên 17/12/2026 (trưởng nhóm)

1. Chọn giữ chỗ số phút và cắt thời hạn, thay vì từ chối khi không đủ trọn thời hạn, kết thúc phiên khi vượt, hoặc ghi
   là hạn chế.

### Quyết định kỹ thuật

1. Phần giữ chỗ tính bằng `ttl_minutes + extension_minutes` của dòng phiên (bằng `expiresAt − readyAt` khi đã sẵn sàng),
   không cần cột mới.
2. Gia hạn khóa dòng phiên rồi mới khóa tài khoản, cùng thứ tự với ghi sổ khi kết thúc phiên; dòng phiên chỉ được cập nhật
   sau khi đã có khóa tài khoản, nên tạo phiên đang giữ khóa tài khoản không chờ dòng phiên này (cùng lý do với review
   PR #72).
3. Ghi sổ lấy giá trị nhỏ hơn giữa số phút làm tròn lên và thời hạn cộng gia hạn. Các đường kết thúc phiên hiện có
   (`terminateIf`, `loseSession`) đã cắt `endedAt` về `expiresAt`; phép cắt ở bước ghi sổ là chốt phòng hờ cho đường kết
   thúc thêm sau này.
4. Phiên vắt qua ranh giới tuần được ghi sổ vào tuần chứa `endedAt` (BR-M1.3); tuần cũ giữ chỗ cả phần sẽ ghi sang tuần
   sau, chấp nhận vì chỉ làm trần chặt hơn.
5. Hạn chế đã biết: giảm `weeklyMinutes` hoặc đổi tài khoản cha khi đang có phiên giữ chỗ không cắt phiên đang chạy.
