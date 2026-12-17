# Thiết kế giao diện và trải nghiệm người dùng

| Thuộc tính | Giá trị |
|---|---|
| Mã tài liệu | CR-DOC-11 |
| Phiên bản | 1.4 |
| Ngày ban hành | 17/12/2026 |
| Tài liệu liên quan | CR-DOC-01, CR-DOC-10 (use case), CR-DOC-03 mục 6 (giao thức terminal), AGENTS.md mục 4 |

## 1. Phạm vi

Tài liệu quy định nguyên tắc trải nghiệm, hệ thống thiết kế, sơ đồ màn hình, danh mục màn hình, bố cục các màn hình
chính và cách hiển thị trạng thái. Chi tiết từng màn hình thuộc tài liệu module sở hữu màn hình đó.

## 2. Nguyên tắc trải nghiệm

| Mã | Nguyên tắc | Áp dụng |
|---|---|---|
| UX1 | Người dùng luôn biết hệ thống đang làm gì | Mọi thao tác chờ quá 1 giây có trạng thái cụ thể: "Đang chuẩn bị môi trường", "Vị trí trong hàng đợi: 3", "Đang khôi phục tiến độ (2/4 bước)" |
| UX2 | Không làm mất công sức của sinh viên | Mất kết nối tự kết nối lại; sự cố hạ tầng có nút "Tiếp tục" và khôi phục tiến độ; cảnh báo trước khi phiên hết hạn hoặc bị thu hồi do không hoạt động |
| UX3 | Thao tác không đảo ngược được phải xác nhận | Nộp bài thi (xác nhận hai lần), mở gợi ý có trừ điểm (hiển thị mức trừ), kết luận hủy kết quả, công bố điểm |
| UX4 | Thời gian rõ ràng | Đồng hồ còn lại luôn hiển thị trên trang làm bài; giờ hiển thị theo giờ Việt Nam; thời gian bù giờ hiển thị riêng |
| UX5 | Lỗi nói được cách khắc phục | Thông điệp lỗi theo mã lỗi (CR-DOC-03 mục 3.4) bằng ngôn ngữ của người dùng, kèm việc người dùng có thể làm tiếp |
| UX6 | Bàn phím là chính trên trang làm bài | Terminal nhận mọi phím; phím tắt của trang không xung đột với phím của shell; có phím tắt chuyển tiêu điểm giữa hướng dẫn và terminal |
| UX7 | Khả năng tiếp cận | Độ tương phản đạt WCAG 2.1 mức AA; trạng thái không chỉ biểu đạt bằng màu (kèm biểu tượng và chữ); điều hướng được bằng bàn phím |

## 3. Thiết bị

| Nhóm màn hình | Thiết bị |
|---|---|
| Trang làm bài, phòng chờ thi, soạn bài lab, chạy thử | Máy tính, chiều rộng từ 1024 px; màn hình nhỏ hơn hiển thị thông báo yêu cầu dùng máy tính |
| Các màn hình còn lại (lớp, lộ trình, lịch thi, điểm, thông báo, giám sát kỳ thi, phúc khảo) | Máy tính và điện thoại, chiều rộng từ 360 px |

## 4. Hệ thống thiết kế

| Thành phần | Lựa chọn |
|---|---|
| Thư viện thành phần | shadcn/ui (Radix UI, Tailwind CSS); mã thành phần nằm trong `web/src/shell/ui` |
| Định hướng thẩm mỹ | "Bản vẽ kỹ thuật": nền giấy kẻ lưới 24 px, mực xanh đậm, xanh bản vẽ làm màu chính, cam tín hiệu cho thời gian và cảnh báo; góc vuông; đường kẻ 1 px thay cho bóng đổ; các mục đánh dấu bằng ký hiệu ("A — Điều hướng", số thứ tự 01, 02); nhãn mục, tiêu đề cột, nhãn trạng thái dùng chữ mono in hoa. Chọn từ ba hướng dựng thử (phòng lab, lò luyện, bản vẽ kỹ thuật) tham khảo các DESIGN.md của designmd.app và getdesign.md. Token tại `web/src/shell/theme/theme.css`; `DESIGN.md` ở gốc kho mã mô tả hướng này theo định dạng DESIGN.md cho trợ lý AI, kiểm thử giữ token của hai tệp khớp nhau; kiểm thử tự động bảo đảm các cặp chữ trên nền đạt 4,5:1 |
| Phông chữ | Space Grotesk cho tiêu đề và nút chính; IBM Plex Sans cho nội dung; IBM Plex Mono cho nhãn, số liệu, terminal và mã. Cả ba có bộ ký tự tiếng Việt |
| Biểu tượng | Lucide |
| Chế độ màu | Sáng, tối, theo hệ điều hành (mặc định); chọn ở menu tài khoản, lưu trên trình duyệt; terminal luôn nền tối |
| Màu trạng thái | Đạt, chưa đạt, đang kiểm tra, đã ghi nhận, gián đoạn, đã nộp; mỗi trạng thái có màu, biểu tượng và nhãn chữ |
| Biểu đồ | Recharts cho tiến độ lớp, kết quả kỳ thi, sức chứa của máy phiên |

### 4.1. Ngôn ngữ giao diện

| Mục | Thiết kế |
|---|---|
| Ngôn ngữ | Tiếng Việt (`vi`, mặc định) và tiếng Anh (`en`) cho mọi văn bản của giao diện (CR-DOC-01 US-P2) |
| Thư viện | i18next và react-i18next; định dạng ngày giờ, số bằng `Intl` theo ngôn ngữ đang chọn (`vi-VN`; `en-GB` để giờ 24 tiếng và ngày trước tháng như tiếng Việt), múi giờ `Asia/Ho_Chi_Minh` |
| Tệp dịch | `web/src/locales/<ngôn ngữ>/<không gian>.json`; không gian `shell` cho khung chung và `runtime`, `content`, `learning` cho thành phần của từng module; mỗi module chỉ sửa không gian của mình |
| Khóa dịch | Viết trong mã thay cho văn bản; không đặt văn bản hiển thị trực tiếp trong JSX. Khóa không tồn tại là lỗi kiểu TypeScript; kiểm thử trong CI báo lỗi khi hai ngôn ngữ khác tập khóa hoặc biến, khi JSX hoặc thuộc tính `aria-label`, `title`, `placeholder`, `alt` có văn bản viết thẳng |
| Lỗi từ API | Dịch theo khóa `errors.<code>` của RFC 9457, tra ở không gian của module trả lỗi rồi tới `shell` (mã dùng chung); mã chưa có bản dịch hiển thị thông điệp chung kèm `code`; kèm mã tra cứu là 8 ký tự đầu của `traceId` để người dùng gửi khi cần hỗ trợ; `detail` dành cho nhà phát triển, không hiển thị |
| Chọn ngôn ngữ | Thứ tự: claim `locale` của token, lựa chọn lưu trên trình duyệt, `navigator.languages`; đổi ở menu tài khoản; lưu vào thuộc tính `locale` của người dùng trong Keycloak qua Account API (người dùng có vai trò `manage-account` của client `account`; User Profile chỉ cho quản trị sửa họ tên, email để sinh viên không tự đổi tên hiển thị trên giám sát kỳ thi, bảng điểm) rồi làm mới token, token mang claim `locale` để các dịch vụ biết ngôn ngữ người dùng; lưu thất bại thì giữ lựa chọn trên trình duyệt và báo cho người dùng |
| Trang đăng nhập | Theme mặc định của Keycloak (có bản tiếng Việt), realm bật hai ngôn ngữ; giao diện truyền ngôn ngữ đang chọn bằng tham số `ui_locales` khi chuyển tới trang đăng nhập và đăng xuất |
| Nội dung bài lab | Hiển thị nguyên văn theo `metadata.language`; trang làm bài đặt thuộc tính `lang` của vùng nội dung theo ngôn ngữ bài lab |
| Phông chữ | Space Grotesk, IBM Plex Sans, IBM Plex Mono hỗ trợ cả hai ngôn ngữ |

## 5. Sơ đồ màn hình

```mermaid
flowchart LR
    login[SCR-01 Đăng nhập] --> home{Vai trò}

    home -->|Sinh viên| s1[SCR-10 Trang chủ sinh viên]
    s1 --> s2[SCR-11 Lớp: lộ trình, bài tập, kỳ thi]
    s2 --> s3[SCR-12 Trang làm bài]
    s2 --> s4[SCR-13 Phòng chờ thi] --> s3
    s2 --> s5[SCR-14 Kết quả, bản ghi, phúc khảo]

    home -->|Giảng viên, trợ giảng| g1[SCR-20 Trang chủ giảng viên]
    g1 --> g2[SCR-21 Quản lý lớp, nhập danh sách]
    g1 --> g3[SCR-22 Lộ trình, bài tập, tiến độ]
    g1 --> g4[SCR-23 Thư viện bài lab]
    g4 --> g5[SCR-24 Soạn bài lab] --> g6[SCR-25 Chạy thử, xuất bản]
    g1 --> g7[SCR-26 Lên lịch kỳ thi]
    g1 --> g8[SCR-27 Giám sát kỳ thi] --> g9[SCR-28 Xem trực tiếp, bản ghi]
    g8 --> g10[SCR-29 Tín hiệu gian lận, biên bản]
    g1 --> g11[SCR-30 Bảng điểm, công bố, phúc khảo]

    home -->|Quản trị| a1[SCR-40 Sức chứa, hàng đợi, phiên]
    a1 --> a2[SCR-41 Tài khoản, hạn mức]
    a1 --> a3[SCR-42 Tham số hệ thống]

    home --> n1[SCR-02 Thông báo]
```

## 6. Danh mục màn hình

| Mã | Màn hình | Vai trò | Module | Use case |
|---|---|---|---|---|
| SCR-01 | Đăng nhập (tài khoản trường hoặc cục bộ) | Mọi người dùng | Nền tảng | UC01 |
| SCR-02 | Thông báo | Mọi người dùng | M3 | |
| SCR-10 | Trang chủ sinh viên: kỳ thi sắp tới, bài tập sắp hết hạn, lượt làm bài đang dở | Sinh viên | M3 | UC02 |
| SCR-11 | Lớp: lộ trình (bài đã mở, bị khóa), bài tập (hạn, số lượt, điểm), kỳ thi | Sinh viên | M3 | UC02 |
| SCR-12 | Trang làm bài | Sinh viên | M2 (nhúng thành phần terminal của M1) | UC03, UC04, UC05 |
| SCR-13 | Phòng chờ thi | Sinh viên | M3 | UC05 |
| SCR-14 | Kết quả từng bước, bản ghi phiên, gửi phúc khảo | Sinh viên | M3 | UC06 |
| SCR-20 | Trang chủ giảng viên: lớp, kỳ thi sắp tới, tín hiệu và phúc khảo chờ xử lý | Giảng viên, trợ giảng | M3 | |
| SCR-21 | Quản lý lớp: danh sách, nhập CSV có xem trước lỗi, thành viên giảng dạy, hạn mức giờ máy của lớp kèm trần của giảng viên và phần đã chia | Giảng viên | M3 | UC11 |
| SCR-22 | Lộ trình, bài tập, chính sách quá hạn, gia hạn riêng, tiến độ lớp; cảnh báo tải gần hạn nộp khi giao bài tập | Giảng viên | M3 | UC12, UC13 |
| SCR-23 | Thư viện bài lab: của tôi, được chia sẻ; lọc theo ngôn ngữ; nhân bản | Giảng viên | M2 | UC10 |
| SCR-24 | Soạn bài lab: form theo phần (chọn ngôn ngữ nội dung), tab YAML, xem trước với biến thể | Giảng viên | M2 | UC07 |
| SCR-25 | Chạy thử (terminal, chạy từng lệnh kiểm tra, chạy lời giải), kết quả kiểm thử khi xuất bản kèm bộ nhớ cao nhất của từng seed so với giới hạn | Giảng viên | M2 | UC08, UC09 |
| SCR-26 | Lên lịch kỳ thi: bài lab, giờ, hạn vào thi, phản hồi, gợi ý; sức chứa khả dụng theo khung giờ; khi không đủ chỗ: phần thiếu và khung giờ gợi ý | Giảng viên | M3 | UC14 |
| SCR-27 | Giám sát kỳ thi: bảng sinh viên, trạng thái, tiến độ, bù giờ, tín hiệu | Giảng viên, trợ giảng | M3 | UC15 |
| SCR-28 | Xem trực tiếp terminal, xem lại bản ghi | Giảng viên, trợ giảng | M3 (nhúng thành phần của M1) | UC15 |
| SCR-29 | Tín hiệu gian lận, đề xuất và biên bản | Giảng viên, trợ giảng | M3 | UC16 |
| SCR-30 | Bảng điểm, xuất CSV, công bố điểm, xử lý phúc khảo | Giảng viên (trợ giảng xem, góp ý) | M3 | UC17, UC18 |
| SCR-40 | Sức chứa của máy phiên theo mức tài nguyên, trạng thái kết nối máy phiên, hàng đợi, đặt trước, phiên đang chạy, lần phát hiện dùng CPU bất thường; phòng thử để quản trị viên tự tạo phiên, dùng terminal, xem lại bản ghi (spec 015) | Quản trị | M1 | UC20 |
| SCR-41 | Tài khoản, vai trò, trần hạn mức của từng giảng viên (giờ máy, phiên đồng thời, chỗ × giờ đặt trước) và mức đã dùng; lịch sử phát hiện dùng CPU bất thường của người dùng. Phần hạn mức ở `/admin/quotas` (M1, spec 017); tài khoản, vai trò trên Keycloak; lịch sử CPU bất thường ở SCR-40 | Quản trị | Nền tảng, M1 | UC19 |
| SCR-42 | Tham số hệ thống theo nhóm: giá trị, mặc định, khoảng hợp lệ, phạm vi hiệu lực, lịch sử sửa | Quản trị | Nền tảng (gọi API của M1, M2, M3) | UC22 |

## 7. Bố cục các màn hình chính

Phác thảo dưới đây xác định vị trí và nội dung; hình ảnh cụ thể được chốt qua nguyên mẫu (mục 9).

### 7.1. SCR-12 Trang làm bài

```text
┌──────────────────────────────────────────────────────────────────────────────────────────┐
│ ← Lớp IT3070  │  Cấu hình nginx cho người dùng dịch vụ   │ ⏱ Còn 42:15 (+3:00 bù)  [Nộp bài] │
├───────────────────────────────┬──────────────────────────────────────────────────────────┤
│ Tiến độ  ██████░░░░  2/4 bước │ root@lab:~# useradd -m -s /bin/bash deploy                │
│ Điểm tạm thời  40/100         │ root@lab:~# id deploy                                     │
│                               │ uid=1001(deploy) gid=1001(deploy) groups=1001(deploy)     │
│ ✔ 1. Tạo người dùng      20đ  │ root@lab:~# █                                             │
│ ✔ 2. Thêm vào nhóm       20đ  │                                                           │
│ ● 3. Chuẩn bị nội dung   20đ  │                                                           │
│   Tạo /srv/site/index.html    │                                                           │
│   chứa đúng chuỗi page4k2…    │                                                           │
│   [Kiểm tra]  [Gợi ý (−25%)]  │                                                           │
│ ○ 4. Cấu hình nginx      40đ  │                                                           │
│ ○ 5. Tiến trình lạ (trả lời)  │                                                           │
│   PID của tiến trình nghe     │                                                           │
│   cổng 9142?                  │                                                           │
│   [________] [Trả lời] 2/3 lần│                                                           │
├───────────────────────────────┴──────────────────────────────────────────────────────────┤
│ ● Môi trường sẵn sàng · kết nối ổn định · phiên hết hạn lúc 15:42      [Gia hạn] [Ctrl+\] │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

- Thanh ngăn giữa hai cột kéo được; tỉ lệ được ghi nhớ trên trình duyệt; `Ctrl+\` thu gọn hoặc mở cột hướng dẫn.
- Kỳ thi: nút "Gia hạn" ẩn; nút "Kiểm tra" và "Gợi ý" hiển thị theo cấu hình; đồng hồ tính tới giờ kết thúc chung.
- Bước trả lời: ô nhập kèm gợi ý định dạng và số lần còn lại; trả lời sai hiển thị "Chưa đúng — còn n lần"; ở kỳ thi
  `RECORDED_ONLY`, `DISABLED` ô nhập vẫn hiển thị, nút ghi "Lưu câu trả lời" và không hiện số lần.
- Bước chẩn đoán trắc nghiệm: danh sách ô chọn (một hoặc nhiều), nút "Nộp chẩn đoán" có hộp xác nhận khi chỉ được nộp
  một lần. Trước khi nộp, nút "Kiểm tra" của các bước khác mờ đi kèm chú thích "Nộp chẩn đoán trước khi kiểm tra".
- Phiên ở trạng thái chuẩn bị, hàng đợi hoặc khôi phục: cột terminal hiển thị trạng thái theo UX1 thay cho terminal.
- Khung `warning` từ máy chủ hiển thị thành dải cảnh báo trên terminal kèm đồng hồ tới `terminateAt`: "Không có thao tác
  — phiên sẽ kết thúc lúc …" (`IDLE`) hoặc "Môi trường đang dùng CPU liên tục ở mức cao, ảnh hưởng người khác. Hãy dừng
  tiến trình nặng (Ctrl+C, `kill`); nếu tiếp diễn, phiên sẽ kết thúc lúc …" (`CPU_ABUSE`). Khung `warning-cleared` cùng mã thì ẩn dải cảnh báo.

### 7.2. SCR-13 Phòng chờ thi

```text
┌──────────────────────────────────────────────────────────────┐
│ Kỳ thi giữa kỳ — Quản trị Linux (IT3070)                      │
│ Bắt đầu 09:00 · Kết thúc 10:30 · Vào thi trước 09:15          │
│                                                              │
│                  Còn 06:42 tới giờ thi                        │
│                                                              │
│ Kiểm tra trước khi thi                                        │
│  ✔ Trình duyệt hỗ trợ                                         │
│  ✔ Kết nối terminal (độ trễ 38 ms)        [Thử lại]           │
│                                                              │
│ Quy chế: không gợi ý · kiểm tra chỉ báo "đã ghi nhận" ·       │
│ phiên được ghi lại · nộp bài là kết thúc                      │
│                                                              │
│                    [ Vào thi ] (mở lúc 09:00)                 │
└──────────────────────────────────────────────────────────────┘
```

Phòng chờ mở trước giờ thi 15 phút. Kiểm tra kết nối cấp một môi trường mẫu ngắn (bài lab hệ thống "kiểm tra kết nối",
thời hạn 5 phút), mở terminal, đo độ trễ khứ hồi rồi thu hồi môi trường.

### 7.3. SCR-27 Giám sát kỳ thi

```text
┌──────────────────────────────────────────────────────────────────────────────────────────┐
│ Giám sát: Kỳ thi giữa kỳ · Đang diễn ra · còn 51:20   Đã vào 28/30 · Gián đoạn 1 · Nộp 2 │
├──────────────────────────────────────────────────────────────────────────────────────────┤
│ Lọc: [Tất cả ▾] [Có tín hiệu]  Tìm: [______]                                              │
│ MSSV      Họ tên             Trạng thái     Tiến độ (chấm ngầm)   Bù giờ   Tín hiệu        │
│ 20215001  Nguyễn Văn A       ● Đang làm     ███░░  3/5 (2 phút)   —        —      [Xem]    │
│ 20215002  Trần Thị B         ⚠ Gián đoạn    ██░░░  2/5            +2:10    —      [Xem]    │
│ 20215003  Lê Văn C           ✔ Đã nộp       █████  5/5            —        1      [Xem]    │
│ 20215005  Đỗ Văn E           ● Đang làm ⚡   ██░░░  2/5            —        —      [Xem]    │
│ 20215004  Phạm Thị D         ○ Chưa vào     —                     —        —               │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

Biểu tượng ⚡ là cảnh báo phiên dùng CPU bất thường (AC-L2.10); di chuột hiển thị thời điểm và mức dùng. Cảnh báo không
phải tín hiệu gian lận; giám thị xem trực tiếp terminal để quyết định.

Cột "Bù giờ" hiển thị tách bù giờ tự động và thời gian được cộng. Với sinh viên chưa nộp, giảng viên phụ trách có nút
"Cộng giờ" mở hộp thoại nhập số phút (giới hạn bởi số phút còn được cộng, AC-L2.12) và lý do bắt buộc; trợ giảng có nút
"Đề xuất cộng giờ" với cùng các trường. Đề xuất chờ duyệt hiện thành nhãn trên dòng của sinh viên và trong một danh sách
ở đầu màn hình; giảng viên phụ trách duyệt hoặc từ chối tại đó. Lịch sử cộng giờ (thời điểm, số phút, lý do, người đề
xuất, người duyệt) xem được trong chi tiết của sinh viên.

Trên điện thoại, bảng chuyển thành danh sách thẻ; xem trực tiếp terminal chỉ có trên máy tính.

### 7.4. SCR-24 Soạn bài lab

```text
┌──────────────────────────────────────────────────────────────────────────────────────────┐
│ Bài lab: Khắc phục sự cố máy chủ web · Nháp v3     [Form | YAML]   [Chạy thử] [Xuất bản]   │
├──────────────────┬───────────────────────────────────────┬───────────────────────────────┤
│ Thông tin chung  │ Bước 2: Trang hoạt động trở lại        │ Xem trước (seed 17)            │
│ Tham số (2)      │ Tiêu đề  [Trang hoạt động trở lại   ]  │ 2. Trang hoạt động trở lại     │
│ Môi trường       │ Điểm     [70]                          │ Trang http://127.0.0.1:8143/   │
│ Lỗi cài sẵn (4)  │ Mô tả    [Trang `http://127.0.0.1:…]   │ trả về nội dung ban đầu.       │
│ Bước (2)         │ Loại  (•) Kiểm tra  ( ) Trả lời        │                                │
│                  │ Lệnh kiểm tra                          │                                │
│  1. nginx …      │ ┌───────────────────────────────────┐  │ Tham số: port=8143             │
│ ▸2. Trang …      │ │ test "$(curl -sf http://…)" = …  │  │          marker=9f2c41ab07de   │
│ Lời giải         │ └───────────────────────────────────┘  │ Lỗi cài sẵn: serviceStopped,   │
│                  │ ⚠ Tham số 'markr' chưa được khai báo   │              portConflict      │
└──────────────────┴───────────────────────────────────────┴───────────────────────────────┘
```

### 7.5. SCR-26 Lên lịch kỳ thi khi không đủ sức chứa

Với kỳ thi đã lên lịch, khi sĩ số lớp tăng mà không tăng được số chỗ đặt trước (AC-L2.13), trang kỳ thi hiển thị dải
cảnh báo "Thiếu n chỗ đặt trước" kèm nguyên nhân (thiếu sức chứa hoặc hết ngân sách chỗ × giờ), nút "Thử lại" và gợi ý
khung giờ còn đủ chỗ như bố cục dưới đây.

```text
┌──────────────────────────────────────────────────────────────────────────────┐
│ Lên lịch kỳ thi · Lớp IT3070 (45 sinh viên) · Bài lab: Khắc phục máy chủ web  │
│ Ngày [24/10/2026]  Bắt đầu [09:00]  Kết thúc [10:30]  Vào thi trước [09:15]   │
│                                                                              │
│ ⚠ Khung giờ này không đủ chỗ: cần 45, còn 32 (thiếu 13).                      │
│   Khung giờ gần nhất còn đủ chỗ (cùng thời lượng 90 phút):                    │
│   ( ) 24/10 13:30–15:00 · còn 48 chỗ                                          │
│   ( ) 24/10 15:00–16:30 · còn 52 chỗ                                          │
│   ( ) 25/10 09:00–10:30 · còn 60 chỗ                                          │
│                                                                              │
│                                    [Chọn giờ khác]  [Dùng khung giờ đã chọn]  │
└──────────────────────────────────────────────────────────────────────────────┘
```

Số chỗ cần bằng số sinh viên của lớp. Khung giờ gợi ý có cùng thời lượng, bắt đầu từ giờ giảng viên nhập trở đi.
Màn hình hiển thị thêm ngân sách chỗ × giờ đặt trước còn lại trong tháng của giảng viên (ví dụ "đã dùng 135/300").

### 7.6. SCR-42 Tham số hệ thống

```text
┌──────────────────────────────────────────────────────────────────────────────────────────┐
│ Tham số hệ thống                                                                          │
├──────────────────────────────────────────────────────────────────────────────────────────┤
│ [Kỳ thi] [Phiên và đặt trước] [Dùng CPU bất thường] [Hạn mức mặc định] [Bản ghi phiên] [Soạn bài, chấm] │
│                                                                                          │
│ Tham số                         Giá trị    Mặc định  Khoảng     Sửa gần nhất              │
│ Trần cộng giờ của giảng viên    [ 45 ] ph  30        0–120      admin1, 18/10 09:12  [⟲]  │
│ Trần bù giờ tự động             [ 15 ] ph  15        0–60       —                    [⟲]  │
│ Thời lượng tối đa của kỳ thi    [180 ] ph  180       30–300     —                    [⟲]  │
│ ⓘ Áp dụng cho kỳ thi lên lịch từ khi lưu; kỳ thi đã lên lịch giữ giá trị cũ.              │
│                                                              [Hủy]  [Lưu thay đổi (1)]   │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

Mỗi nhóm hiển thị câu ghi phạm vi hiệu lực theo CR-DOC-01 mục 5.6. Ô giá trị kiểm tra khoảng hợp lệ ngay khi nhập; giá
trị khác mặc định được đánh dấu. "Lưu thay đổi" mở hộp xác nhận liệt kê từng tham số với giá trị cũ và mới. Nút ⟲ mở lịch
sử sửa của tham số. Khi API của một module không phản hồi, nhóm tham số của module đó báo lỗi và chỉ đọc; các nhóm khác
vẫn dùng được. Module chưa cung cấp API tham số (trả 501 hoặc chưa có trong hợp đồng) thì nhóm của module đó vẫn hiện,
báo chưa sẵn sàng và chỉ đọc. Nhóm "Bản ghi phiên" gồm `recording.*` của M1 (spec 016).

## 8. Trạng thái và thông báo

### 8.1. Trạng thái lượt làm bài trên giao diện

| Trạng thái hệ thống | Hiển thị cho sinh viên |
|---|---|
| `ENV_PENDING` (chưa có chỗ) | "Đang chờ môi trường — vị trí trong hàng đợi: n" |
| `ENV_PENDING` (đang cấp) | "Đang chuẩn bị môi trường" |
| `RESTORING` | "Đang khôi phục tiến độ (k/n bước)" |
| `IN_PROGRESS` | Trang làm bài |
| `ENV_LOST` | "Môi trường gặp sự cố hạ tầng. Tiến độ đã được lưu." + nút "Tiếp tục"; với kỳ thi: "Đồng hồ tạm dừng, thời gian gián đoạn được bù" |
| `SUSPENDED` | "Phiên đã kết thúc do hết hạn, không hoạt động, vượt giới hạn bộ nhớ, lỗi môi trường hoặc dùng CPU bất thường. Tiến độ đã được lưu." + nút "Tiếp tục"; lý do cụ thể hiển thị theo `endReason`. Với kỳ thi: "Môi trường đã dừng do vượt giới hạn bộ nhớ hoặc lỗi môi trường. Tiến độ theo lần chấm gần nhất đã được lưu; thời gian làm bài vẫn tiếp tục." + nút "Tiếp tục" |
| `GRADING` | "Đang chấm bài" |
| `GRADED` | Kết quả (luyện tập, bài tập) hoặc "Đã nộp — điểm sẽ có khi giảng viên công bố" (kỳ thi) |

### 8.2. Thông báo

Thông báo trong ứng dụng cho mọi sự kiện dưới đây; email cho sự kiện đánh dấu ✉. Thông báo do M3 phát, email gửi qua
outbox (CR-DOC-01 L15). Mỗi mẫu thông báo và email có bản tiếng Việt và tiếng Anh; M3 lưu claim `locale` của người dùng
mỗi lần đăng nhập và gửi theo ngôn ngữ đó (mặc định tiếng Việt).

| Sự kiện | Người nhận | Email |
|---|---|---|
| Bài tập mới, bài tập sắp hết hạn (24 giờ) | Sinh viên | ✉ (bài tập mới) |
| Kỳ thi được lên lịch, kỳ thi bắt đầu sau 24 giờ | Sinh viên | ✉ |
| Gia hạn riêng | Sinh viên được gia hạn | ✉ |
| Kỳ thi thiếu chỗ sau khi sĩ số lớp tăng | Giảng viên phụ trách | ✉ |
| Được cộng giờ thi | Sinh viên được cộng giờ | |
| Điểm kỳ thi được công bố | Sinh viên | ✉ |
| Biên bản gian lận | Sinh viên liên quan | ✉ |
| Kết quả phúc khảo | Sinh viên | ✉ |
| Yêu cầu phúc khảo mới, đề xuất biên bản của trợ giảng, đề xuất cộng giờ của trợ giảng | Giảng viên phụ trách | |
| Kiểm thử bài lab khi xuất bản hoàn tất | Giảng viên tác giả | |
| Kỳ thi không đủ sức chứa khi đổi giờ | Giảng viên | ✉ |

## 9. Nguyên mẫu và đánh giá trải nghiệm

1. Dựng nguyên mẫu tương tác cho SCR-12, SCR-13, SCR-27, SCR-24 với dữ liệu giả, theo hệ thống thiết kế tại mục 4.
2. Trưởng nhóm đánh giá theo 10 nguyên tắc khả dụng của Nielsen và nguyên tắc UX1–UX7; kết quả ghi thành danh sách vấn đề
   có mức độ.
3. Thử với 3–5 sinh viên theo nhiệm vụ cụ thể ("bắt đầu bài lab và hoàn thành bước 1", "vào thi và nộp bài"); ghi lại
   điểm người dùng bị vấp.
4. Sửa nguyên mẫu; chốt thành token theme và thành phần dùng chung trước khi các module dựng màn hình.

## Lịch sử thay đổi

| Phiên bản | Ngày | Nội dung |
|---|---|---|
| 1.0 | 26/10/2026 | Ban hành lần đầu |
| 1.1 | 17/12/2026 | SCR-12: ẩn dải cảnh báo khi nhận khung `warning-cleared` (CR-DOC-03 mục 6) |
| 1.2 | 17/12/2026 | SCR-40: thêm phòng thử của quản trị viên (spec 015) |
| 1.3 | 17/12/2026 | Mục 7.6: nhóm "Bản ghi phiên", nhóm của module chưa có API tham số (spec 016, #5) |
| 1.4 | 17/12/2026 | SCR-41: phần hạn mức ở /admin/quotas do M1 làm (spec 017) |
