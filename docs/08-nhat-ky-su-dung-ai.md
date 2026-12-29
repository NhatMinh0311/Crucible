# Nhật ký sử dụng công cụ AI

| Thuộc tính | Giá trị |
|---|---|
| Mã tài liệu | CR-DOC-08 |
| Phiên bản | 1.32 |
| Ngày ban hành | 29/12/2026 |

## 1. Mục đích

Tài liệu ghi nhận phạm vi sử dụng công cụ AI trong dự án Crucible, phân định phần việc do thành viên thực hiện và phần
việc do công cụ thực hiện, phục vụ minh bạch học thuật và báo cáo học phần. Nhật ký được bổ sung sau mỗi giai đoạn.

## 2. Công cụ và quy ước

| Mục | Nội dung |
|---|---|
| Công cụ | Claude Code (Anthropic), mô hình Claude Opus 5.5 |
| Hình thức | Trao đổi trực tiếp với công cụ; công cụ đọc, ghi tệp và chạy lệnh trên máy của thành viên khi được cho phép |
| Ghi nhận phần việc của công cụ | Ghi tại nhật ký này theo từng vòng làm việc |

| Ký hiệu | Ý nghĩa |
|---|---|
| **TV-QĐ** | Thành viên quyết định hoặc đặt yêu cầu |
| **TV-TH** | Thành viên trực tiếp thực hiện |
| **AI-ĐX** | Công cụ đề xuất, thành viên chọn hoặc chấp thuận |
| **AI-TH** | Công cụ trực tiếp thực hiện (soạn tài liệu, viết mã, chạy kiểm thử) |

### 2.1. Quy trình ghi nhật ký

Mỗi giai đoạn là một mục cấp 2 (`## n. Giai đoạn k — <tên>`), gồm các phần cố định theo thứ tự: thông tin chung, phần
việc của thành viên, phần việc của công cụ, sản phẩm, quá trình làm việc, các lần điều chỉnh hướng, ước lượng tỷ lệ
đóng góp.

| Thời điểm | Ghi vào | Nội dung |
|---|---|---|
| Thành viên đặt bài toán hoặc yêu cầu mới | Bảng "Quá trình làm việc": thêm một vòng | Bài toán, việc công cụ thực hiện, kết quả đánh giá của thành viên |
| Thành viên trả lời câu hỏi quyết định của công cụ | Bảng "Quyết định của thành viên" | Câu hỏi, các phương án, phương án được chọn |
| Đề xuất hoặc sản phẩm của công cụ không đạt và được điều chỉnh | Bảng "Các lần điều chỉnh hướng" | Đề xuất ban đầu, điều chỉnh của thành viên |
| Công cụ phát hiện lỗi qua kiểm thử | Bảng "Phần việc của công cụ" | Lỗi và cách khắc phục |
| Kết thúc giai đoạn | Các phần còn lại; mục "Lịch sử thay đổi" | Tổng hợp, ước lượng tỷ lệ; tăng phiên bản tài liệu |

Quy định:
- Mỗi vòng ghi kết quả đánh giá thực tế, kể cả khi kết quả không đạt.
- Nhật ký được cập nhật trong cùng pull request với sản phẩm của vòng đó.
- Mỗi thành viên sử dụng công cụ AI ghi phần của mình; cột "Người sử dụng công cụ" xác định người ghi.
- Quyết định nghiệp vụ và trải nghiệm người dùng do thành viên đưa ra; công cụ trình bày phương án kèm đề xuất và lý do.

## 3. Giai đoạn 1 — Chọn đề tài và thiết kế hệ thống

| Mục | Nội dung |
|---|---|
| Thời gian | 16/10/2026 – 17/10/2026 |
| Người sử dụng công cụ | Trưởng nhóm (`NhatMinh0311`) |
| Phạm vi | Chọn đề tài; đặc tả yêu cầu; kiến trúc; hợp đồng giữa module; vận hành; bảo mật; rủi ro và lộ trình; quy trình phát triển |

### 3.1. Phần việc của thành viên

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Bối cảnh đề tài | Mục tiêu đề tài: nghiệp vụ phong phú, có nhu cầu thực tế, hệ thống đủ phức tạp để thực hành DevOps; chia việc theo module, thành viên làm fullstack | TV-QĐ |
| Hướng chọn đề tài | Tiếp cận theo thứ tự domain, nghiệp vụ, bài toán; nhóm quan tâm ngân hàng, học tập, y tế | TV-QĐ |
| Chọn đề tài | Chọn nền tảng thực hành có môi trường riêng và chấm tự động (domain học tập, sandbox) thay cho đề xuất ngân hàng của công cụ | TV-QĐ |
| Yêu cầu thiết kế | Thực hiện thiết kế hệ thống đầy đủ các bước theo khung của dự án thực tế | TV-QĐ |
| Hạ tầng | Dùng máy cá nhân 38 GB bộ nhớ, tạo máy ảo làm cụm; hỏi khả năng dùng máy của thành viên khác (macOS, Windows) | TV-QĐ |
| Công nghệ, tên | Go cho M1, Spring Boot cho M2 và M3; tên tiếng Anh cho dự án | TV-QĐ |
| Duyệt và chỉnh sửa | Loại bỏ phần so sánh với đề tài chấm bài lập trình; yêu cầu được tham gia các quyết định nghiệp vụ và trải nghiệm người dùng; hỏi mức đầy đủ của thiết kế so với khung thực tế | TV-QĐ |
| Mô hình cung cấp | Đặt câu hỏi giữa bán gói dịch vụ và mã nguồn mở tự cài; chọn phương án kết hợp | TV-QĐ |
| Sức chứa và lạm dụng tài nguyên | Nêu trường hợp chưa có: ước lượng tài nguyên của bài lab và báo giảng viên khi kỳ thi không đủ chỗ; giới hạn tài nguyên theo giảng viên; phiên bị dùng để chạy tiến trình nặng như đào tiền ảo | TV-QĐ |

### 3.2. Quyết định của thành viên

| Câu hỏi | Phương án được chọn | Phương án khác |
|---|---|---|
| Ngôn ngữ của các module | M1 Go (Kubernetes operator); M2, M3 Spring Boot | Toàn bộ Spring Boot; toàn bộ Go |
| Đối tượng người dùng chính | Học phần thực hành tại trường đại học | Người tự học; đào tạo nội bộ doanh nghiệp |
| Học viên có được kiểm tra bước trong kỳ thi | Giảng viên chọn cho từng kỳ thi (`FULL`, `RECORDED_ONLY`, `DISABLED`) | Không cho kiểm tra; cho kiểm tra như luyện tập |
| Trạng thái môi trường khi tiếp tục bài luyện tập | Khôi phục tới các bước đã đạt bằng lời giải mẫu | Môi trường trắng giữ điểm; để học viên chọn |
| Giao diện soạn bài lab | Form theo từng phần, đồng bộ hai chiều với YAML, có chạy thử | Trình soạn YAML; bài lab quản lý bằng Git |
| Cấu trúc kỳ thi | Một bài lab nhiều bước | Nhiều bài làm lần lượt; nhiều bài song song |
| Biến thể khi làm lại bài luyện tập | Biến thể mới mỗi lượt | Giữ nguyên biến thể |
| Chấm ngầm trong kỳ thi | Mỗi 2 phút | Mỗi 5 phút; không chấm ngầm |
| Xử lý tín hiệu gian lận | Biên bản với kết luận bác bỏ, nhắc nhở, hủy kết quả; học viên được thông báo và phúc khảo | Chỉ gắn cờ; cảnh báo và khóa phiên trực tiếp |
| Mô hình cung cấp | Mã nguồn mở tự cài trong đồ án; bản dịch vụ nhiều tổ chức là hướng phát triển | Chỉ tự cài; chỉ dịch vụ thu phí |
| Giấy phép | AGPL-3.0 | Apache-2.0 |
| Bù giờ khi sự cố hạ tầng | Tự động, tối đa 15 phút mỗi học viên | Không giới hạn; giảng viên quyết định |
| Vai trò trong thiết kế giao diện | Thành viên đóng góp ở mức trải nghiệm người dùng, không trực tiếp thiết kế hình ảnh | |
| Căn cứ nhu cầu | Hiện trạng tại trường và khảo sát dự án tương tự trên GitHub, không khảo sát người dùng | Phỏng vấn giảng viên, khảo sát sinh viên |
| Phân vai giữa thành viên và công cụ | Công cụ triển khai (viết mã, soạn tài liệu); thành viên cố vấn, kiểm định giải pháp, nêu trường hợp còn mù mờ | |
| Tài khoản và vào lớp | Đăng nhập bằng tài khoản trường; giảng viên nhập danh sách CSV | Tự đăng ký kèm mã lớp; cả hai |
| Vào thi muộn | Kết thúc chung, có hạn chót được vào thi | Thời lượng riêng; giảng viên chọn |
| Điểm bài tập nhiều lượt | Lượt cao nhất | Lượt cuối; giảng viên chọn |
| Trợ giảng | Có vai trò trợ giảng: giám sát, xem bản ghi, đề xuất biên bản | Nhiều giảng viên ngang quyền; một giảng viên |
| Bài tập quá hạn | Giảng viên chọn không nhận hoặc nhận muộn có trừ điểm; gia hạn riêng | Không nhận |
| Thư viện bài lab | Riêng tư hoặc chia sẻ; người khác chỉ nhân bản | Đồng tác giả; công khai toàn bộ |
| Quy trình AI viết mã | GitHub Spec Kit, `AGENTS.md`, skill `frontend-design` | Superpowers; chỉ `AGENTS.md` |
| Sinh viên xem gì sau công bố điểm thi | Điểm từng bước và bản ghi của mình | Không bản ghi; chỉ điểm tổng |
| Phúc khảo | Trong 7 ngày sau công bố, giảng viên phụ trách quyết định | Không giới hạn thời gian |
| Lộ trình | Không tính điểm học phần | Tính như một đầu điểm |
| Nộp bài thi sớm | Nộp là kết thúc | Được mở lại khi còn giờ |
| Bố cục trang làm bài | Chia đôi hướng dẫn và terminal, kéo được | Terminal toàn màn hình; hai tab |
| Kỳ thi không đủ sức chứa | Báo số chỗ thiếu và gợi ý khung giờ gần nhất còn đủ chỗ | Thêm đề xuất chia ca; chỉ báo lỗi |
| Tài nguyên của một phiên bài lab | Giảng viên chọn mức; kiểm thử khi xuất bản đo bộ nhớ, cảnh báo khi vượt 80%, chặn khi vượt giới hạn | Hệ thống tự chọn mức; không đo |
| Giới hạn tài nguyên theo giảng viên | Trần theo giảng viên do quản trị đặt (giờ máy, phiên đồng thời, chỗ × giờ đặt trước mỗi tháng); giảng viên chia cho các lớp | Quản trị đặt từng lớp; trần theo bộ môn |
| Bài tập cho lớp đông | Cảnh báo mềm khi tải ước tính gần hạn nộp vượt sức chứa | Không cảnh báo |
| Phiên luyện tập dùng CPU bất thường | Cảnh báo, tiếp diễn 5 phút thì kết thúc phiên | Chỉ ghi nhận; hạ mức CPU |
| Phiên thi dùng CPU bất thường | Không kết thúc, báo giám thị | Xử lý như luyện tập |
| Vi phạm nhiều lần | Chỉ ghi nhận, quản trị tự xử lý | Tự động tạm khóa tạo phiên luyện tập |
| Dạng bài bổ sung | Thêm điều tra và trả lời, bảo mật và gia cố vào MVP; viết script để sau | Chỉ hai dạng hiện có; thêm cả viết script |
| Bài mạng nhiều máy | Chuẩn bị hợp đồng (khái niệm máy), hiện thực sau MVP (ADR-0015) | Đưa vào MVP tối đa 2 máy; giữ nguyên |
| Trả lời sai ở bước trả lời | Tối đa N lần do giảng viên đặt, mặc định 3 | Trừ điểm mỗi lần sai; không giới hạn |
| So khớp câu trả lời | Chuẩn hóa khoảng trắng, hoa thường; nhiều đáp án; tùy chọn biểu thức chính quy | Khớp chính xác; thêm kiểu số có sai số |
| Mẫu kịch bản bổ sung | Sự cố tái phát, truy dấu xâm nhập, chuỗi manh mối, cứu dữ liệu, tự động hóa chấm theo hệ quả, chẩn đoán nguyên nhân | Ít quyền nhất (để sau) |
| Số lần chọn khi chẩn đoán trắc nghiệm | Mặc định 1, giảng viên đổi được | Mặc định 3 như tự luận |
| Chấm chẩn đoán nhiều lỗi | Điểm theo từng phương án, chọn sai bị trừ, không âm | Đúng cả tập mới đạt; mỗi lỗi một câu |
| Bài tường lửa cần `NET_ADMIN` | Cấp theo bài lab khai báo, chỉ khi chạy gVisor (ADR-0016) | Không cấp, bỏ bài tường lửa; cấp cho mọi phiên |
| Bài định tuyến | Mô phỏng nhiều mạng con trong một pod, phạm vi mở rộng, kiểm chứng bằng thử nghiệm S7 | Chỉ sửa tuyến trong một mạng con; router là pod riêng với mạng tầng 2 theo phiên |
| Thứ tự chẩn đoán và sửa | Khóa kiểm tra các bước sửa tới khi đã nộp chẩn đoán | Không ràng buộc; chẩn đoán trước khi có terminal |
| Kênh thông báo | Trong ứng dụng và email cho sự kiện quan trọng | Chỉ trong ứng dụng |
| Thiết bị | Làm bài trên máy tính; trang khác dùng được trên điện thoại | Chỉ máy tính |
| Trước giờ thi | Phòng chờ có kiểm tra kết nối | Phòng chờ đơn giản; không có phòng chờ |
| Lý do kết thúc khi môi trường dừng không do hết bộ nhớ | Lý do chung `ENVIRONMENT_FAILED`, giữ `OUT_OF_MEMORY` riêng | Dùng `RESOURCE_ABUSE`; dùng chung `OUT_OF_MEMORY` |
| Phiên thi bị dừng vì hết bộ nhớ hoặc lỗi môi trường | Mở môi trường mới trong thời gian còn lại, không bù giờ | Chỉ quy định không bù giờ; giảng viên quyết định |
| Cộng giờ thi thủ công | Cộng trong lúc thi cho từng sinh viên | Thêm thời gian ưu tiên khai báo trước; chỉ khai báo trước |
| Người được cộng giờ | Giảng viên phụ trách; trợ giảng đề xuất | Cả trợ giảng; thêm quản trị viên |
| Giới hạn cộng giờ | Tối đa 30 phút mỗi sinh viên mỗi kỳ thi, riêng với bù tự động; lý do bắt buộc, ghi nhật ký, thông báo sinh viên | Chung trần 15 phút; không giới hạn |
| Tham số nghiệp vụ cố định trong thiết kế | Quản trị viên chỉnh qua chức năng tham số hệ thống, không cố định trong mã | Giữ cố định; biến môi trường khi triển khai |
| Phạm vi tham số trên giao diện | Tham số nghiệp vụ; tham số kỹ thuật, bảo mật giữ ở cấu hình triển khai | Chỉ nhóm kỳ thi và hạn mức; mọi tham số |
| Thời điểm có hiệu lực | Kỳ thi chốt tham số khi lên lịch; tham số khác có hiệu lực ngay | Mọi thay đổi có hiệu lực ngay |
| Mức đặt tham số | Một giá trị cho toàn bản cài đặt | Giảng viên chỉnh trong giới hạn của quản trị viên |
| Vai trò quản trị cấp cao cho tham số hệ thống | Giữ một vai trò `ADMIN`; tách quản trị nền tảng và quản trị đơn vị ở bản dịch vụ nhiều đơn vị | Quyền riêng cho sửa tham số; thêm `SUPER_ADMIN` |
| Thêm sinh viên sau khi kỳ thi đã lên lịch | Tự tăng số chỗ đặt trước theo sĩ số; không tăng được thì vẫn thêm sinh viên và cảnh báo giảng viên kèm số chỗ thiếu | Không tự tăng; chặn thêm sinh viên khi không đủ chỗ |
| Phạm vi lần giao đầu của chế độ `docker` | Phiên, exec, terminal, sự kiện; đặt trước, hạn mức, tham số trả 501 | Thêm hạn mức và đặt trước |
| Xác thực ở chế độ `docker` | Token Keycloak phát triển | Tắt xác thực khi phát triển |
| Mạng của bài `network: mirror` ở chế độ `docker` | Ra Internet qua mạng `bridge` | Không có mạng |
| Ngôn ngữ giao diện | Tiếng Việt và tiếng Anh cho giao diện, trang đăng nhập, email, thông báo | Chỉ tiếng Việt |
| Ngôn ngữ nội dung bài lab | Một ngôn ngữ do giảng viên chọn, không dịch | Soạn song ngữ |
| Lưu ngôn ngữ người dùng | Thuộc tính `locale` của tài khoản Keycloak | Chỉ lưu trên trình duyệt |
| Ngôn ngữ email, thông báo | Theo ngôn ngữ người nhận | Song ngữ trong một email |

### 3.3. Phần việc của công cụ

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Đề xuất | Tiêu chí chọn đề tài; đề tài cụ thể cho từng domain; đánh giá lại theo cách chia module; cách chia module theo nghiệp vụ cho nền tảng thực hành; đề bài có tham số và lỗi cài sẵn; phương án hạ tầng máy ảo; tên dự án | AI-ĐX |
| Thiết kế kỹ thuật | Kiến trúc ba module và nền tảng; operator và tài nguyên tùy biến; cách ly bằng gVisor; Keycloak; RabbitMQ với outbox; terminal qua gateway; nhóm môi trường ấm và đặt trước; GitOps; hạ tầng máy ảo; sinh biến thể bằng HMAC; lệnh kiểm tra bằng bộ công cụ chỉ đọc; quan sát; phát hành | AI-ĐX |
| Soạn thảo | CR-DOC-01 đến CR-DOC-12, ADR-0001 đến ADR-0013, tài liệu module M1 và mẫu tài liệu module, `README.md`, `CONTRIBUTING.md` | AI-TH |
| Viết mã | Lược đồ và bộ kiểm tra đặc tả bài lab, hai bài lab mẫu, `runtime-api.yaml`, `content-api.yaml`, `events.asyncapi.yaml`, workflow CI, CODEOWNERS, mẫu pull request | AI-TH |
| Kiểm chứng | Lint OpenAPI, kiểm tra AsyncAPI, kiểm tra đặc tả bài lab với tệp hợp lệ và tệp lỗi cố ý; chạy lệnh của CI trên máy; render toàn bộ sơ đồ Mermaid và xem lại hình; kiểm tra tham chiếu chéo giữa tài liệu | AI-TH |
| Khảo sát | Tra cứu dự án tương tự, giấy phép và mức hoạt động qua GitHub API; tra cứu framework và skill cho trợ lý AI | AI-TH |
| Phát hiện lỗi thiết kế qua kiểm tra | Cấu trúc binding AMQP sai trong AsyncAPI; lệnh kiểm tra của bài mẫu gọi chương trình của môi trường, trái nguyên tắc toàn vẹn chấm điểm; sức chứa 2 node phiên không đủ cho kịch bản thi 30 học viên và không còn chỗ cấp lại khi mất node, tăng lên 3 node; lời giải mẫu không chạy được với `PATH` của bộ công cụ kiểm tra, tách chế độ `RESTORE` | AI-TH |

### 3.4. Sản phẩm

| Sản phẩm | Soạn bởi | Yêu cầu và duyệt bởi |
|---|---|---|
| Tài liệu dự án (`docs/`, 12 tài liệu, 13 ADR, tài liệu module) | Công cụ | Thành viên |
| Quy ước cho trợ lý AI (`AGENTS.md`, `CLAUDE.md`) | Công cụ | Thành viên |
| Hợp đồng (`contracts/`) | Công cụ | Thành viên |
| Quy trình và CI (`.github/`, `CONTRIBUTING.md`) | Công cụ | Thành viên |

### 3.5. Quá trình làm việc

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 1 | Chọn domain trong ngân hàng, học tập, y tế; cần hệ thống đủ phức tạp để học DevOps | Tiêu chí chọn, một đề tài cụ thể cho mỗi domain, khuyến nghị đề tài ngân hàng | Bổ sung ràng buộc: chia theo module, thành viên làm fullstack |
| 2 | Chia theo module | Đánh giá độ cân bằng module của từng đề tài | Chọn nền tảng thực hành dù công cụ khuyến nghị ngân hàng |
| 3 | Nền tảng thực hành, lo ngại cách chia module | Chia lại ba module theo nghiệp vụ; vai trò của trưởng nhóm ở M1 | Đạt; hỏi đề bài do giáo viên hay hệ thống tạo |
| 4 | Nguồn đề bài | Giáo viên soạn mẫu có tham số, hệ thống sinh biến thể; bài sửa hệ thống hỏng | Đạt; yêu cầu thiết kế hệ thống |
| 5 | Thiết kế hệ thống | Danh mục tài liệu thiết kế; câu hỏi về hạ tầng, công nghệ, tên | Hỏi khả năng chạy cụm trên ba máy cá nhân |
| 6 | Hạ tầng trên ba máy cá nhân | Phân tích hạn chế, đề xuất máy ảo trên một máy; kiểm tra cấu hình máy | Chọn máy ảo trên máy 38 GB; chọn công nghệ; yêu cầu tên tiếng Anh |
| 7 | Soạn bộ thiết kế | CR-DOC-01, CR-DOC-02 | Không đạt một phần: phần so sánh với đề tài chấm bài lập trình không cần thiết; hỏi khả năng tích hợp máy macOS, Windows |
| 8 | Tiếp tục | Hợp đồng, CR-DOC-03 đến CR-DOC-07, ADR, tài liệu M1, CI; mục máy thành viên tại CR-DOC-04 | Không đạt ở cách làm: công cụ tự chốt nhiều quyết định nghiệp vụ; yêu cầu được hỏi để tham gia; hỏi mức đầy đủ so với khung thực tế |
| 9 | Tham gia quyết định | Đánh giá phần còn thiếu so với khung thực tế; hỏi đợt 1 (đối tượng, phản hồi khi thi, khôi phục, soạn bài) | Chọn phương án cho 4 câu hỏi |
| 10 | Tiếp tục hỏi | Cập nhật tài liệu, hợp đồng theo đợt 1; hỏi đợt 2 (cấu trúc thi, biến thể, chấm ngầm, gian lận) | Chọn phương án cho 4 câu hỏi; hỏi mô hình cung cấp |
| 11 | Mô hình cung cấp | So sánh tự cài, dịch vụ, kết hợp; cập nhật phát hành và cài đặt; hỏi đợt 3 (giấy phép, bù giờ, giao diện) | Chọn kết hợp, AGPL-3.0, bù giờ tối đa 15 phút; đóng góp giao diện ở mức trải nghiệm người dùng |
| 12 | Công cụ AI thế hệ mới cho làm giao diện và viết mã có lập trình viên tham gia; bỏ khảo sát người dùng, thay bằng khảo sát dự án tương tự; phân vai; commit theo hạng mục | Tra cứu framework và skill; khảo sát dự án trên GitHub (CR-DOC-09); tách lịch sử thành commit theo hạng mục | Đạt |
| 13 | Làm các mục còn thiếu, hỏi khi luồng nghiệp vụ chưa rõ | Hỏi đợt 4–6 (tài khoản, thi muộn, điểm bài tập, trợ giảng, quá hạn, thư viện, quy trình AI, công bố, phúc khảo, lộ trình, nộp sớm); ràng buộc dự án; `AGENTS.md`; CR-DOC-10, CR-DOC-11, CR-DOC-12 | Chọn phương án cho các câu hỏi |
| 14 | Hỏi trải nghiệm người dùng của giao diện; hỏi khó khăn khi thành viên dùng Windows | Hỏi đợt 7 (bố cục trang làm bài, thông báo, thiết bị, phòng chờ); hướng dẫn phát triển trên Windows | Chọn phương án cho 4 câu hỏi |
| 15 | Hỏi hệ thống đã ước lượng được sức chứa, báo giảng viên khi kỳ thi không đủ chỗ, giới hạn tài nguyên theo giảng viên chưa | Đối chiếu thiết kế, chỉ ra 4 thiếu sót (phản hồi khi thiếu chỗ, tài nguyên bài lab không được đo, chưa có giới hạn theo giảng viên, bài tập không có cảnh báo tải); hỏi đợt 8 | Chọn phương án cho 4 câu hỏi |
| 16 | Hỏi cơ chế giám sát phiên bị dùng chạy tiến trình nặng | Đối chiếu biện pháp hiện có (chặn mạng, giới hạn tài nguyên, thời hạn); chỉ ra thiếu sót về CPU kéo dài và máy chủ gói có thể bị dùng làm proxy; hỏi đợt 9; cập nhật hợp đồng, tài liệu, backlog | Chọn phương án cho 3 câu hỏi |
| 17 | Hỏi các dạng bài hiện có; hỏi bài quản trị mạng và số pod mỗi phiên | Liệt kê hai dạng hiện có và ba dạng phổ biến chưa hỗ trợ trọn vẹn; phân tích ba mức bài mạng; hỏi đợt 10; thêm bước trả lời, hai bài mẫu, danh mục dạng bài, ADR-0015 | Chọn dạng điều tra và gia cố, để sau dạng viết script; chọn phương án cho 3 câu hỏi |
| 18 | Hỏi thêm dạng bài sáng tạo ít thay đổi | Đề xuất 5 mẫu kịch bản dùng cơ chế sẵn có và 2 dạng cần thay đổi nhỏ; hỏi đợt 11 về chẩn đoán; thêm trắc nghiệm, biến `{{faults}}`, `answerFirst`, bước chẩn đoán trong bài mẫu | Chọn 6 dạng; chọn phương án cho 3 câu hỏi |
| 19 | Hỏi khối lượng thay đổi khi cần nhiều máy cho một phiên; hỏi lại quy trình ra đề và chấm | Phân tích phần hạ tầng giữ nguyên và phần mã cần sửa; chỉ ra mâu thuẫn giữa bài tường lửa và quy định không thêm capability; mô tả đặc tả bài lab, kiểm thử khi xuất bản, chế độ phản hồi; thêm hướng phát triển vào README, ADR-0016 | Giữ một máy mỗi phiên cho MVP, đưa vào hướng phát triển; đồng ý cấp `NET_ADMIN` theo bài lab |
| 20 | Hỏi độ phức tạp của bài thay đổi bảng định tuyến; yêu cầu tra cứu kỹ tài liệu gVisor | Phân tích ba mức (trong một mạng con, nhiều mạng con trong một pod, router là máy riêng); đọc bảng tương thích syscall và mã nguồn netstack của gVisor để xác định cơ chế hỗ trợ; đề xuất user namespace con để không cấp `SYS_ADMIN`; thêm thử nghiệm S7 | Loại mức router là máy riêng; chọn mức nhiều mạng con trong một pod làm hướng phát triển |

### 3.6. Các lần điều chỉnh hướng

| Đề xuất ban đầu của công cụ | Điều chỉnh của thành viên |
|---|---|
| Đề tài chuyển tiền với sổ cái kép | Nền tảng thực hành có môi trường riêng và chấm tự động |
| Tài liệu có mục so sánh với hệ thống chấm bài lập trình | Bỏ phần so sánh; đề tài chấm bài lập trình chỉ là ví dụ về domain nhóm quan tâm |
| Công cụ tự chốt quy tắc nghiệp vụ khi soạn tài liệu | Quyết định nghiệp vụ và trải nghiệm người dùng được hỏi thành viên theo từng đợt (mục 3.2) |

### 3.7. Ước lượng tỷ lệ đóng góp

Ước lượng định tính dựa trên nguồn gốc của từng quyết định và sản phẩm trong lịch sử trao đổi.

| Hạng mục | Thành viên | Công cụ |
|---|---|---|
| Định hướng đề tài, đối tượng, mô hình cung cấp | 70% | 30% |
| Quyết định nghiệp vụ và trải nghiệm người dùng | 55% | 45% |
| Quyết định kiến trúc và công nghệ | 20% | 80% |
| Soạn tài liệu, hợp đồng, CI | 5% | 95% |
| Phát hiện thiếu sót, điều chỉnh hướng | 60% | 40% |
| **Tổng thể giai đoạn** | **khoảng 30%** | **khoảng 70%** |

## 4. Giai đoạn 2 — Thử nghiệm sớm

| Mục | Nội dung |
|---|---|
| Thời gian | Từ 18/10/2026 |
| Người sử dụng công cụ | Trưởng nhóm (`NhatMinh0311`) |
| Phạm vi | Các thử nghiệm S1–S7 tại CR-DOC-06 mục 3; cập nhật thiết kế theo kết quả |

Ở giai đoạn này, công cụ soạn script và phân tích kết quả; thành viên tự chạy lệnh trên máy ảo, đọc kết quả và thực hiện
các phép thử tương tác. Công cụ chỉ chạy trực tiếp lệnh đọc trạng thái và phép đo không ảnh hưởng tới máy chủ của
thành viên.

### 4.1. Phần việc của thành viên

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Thứ tự thử nghiệm | Chọn làm S1 trước vì kết quả quyết định ADR-0003 | TV-QĐ |
| Thực hiện | Dựng máy ảo, cài k3s, gVisor; chạy từng script kiểm thử và gửi kết quả | TV-TH |
| Kiểm thử tương tác | Exec có TTY (nhập liệu, Ctrl-C, đổi kích thước), attach, tách và attach lại | TV-TH |

### 4.2. Phần việc của công cụ

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Chuẩn bị | Cấu hình cloud-init, script tạo máy ảo bằng `virt-install`, script cài gVisor và cấu hình containerd cho k3s | AI-TH |
| Kiểm thử | Script kiểm thử cách ly I1–I8 đo trước và sau NetworkPolicy; thử hai cách gắn bộ công cụ chỉ đọc; đo số tiến trình trên node theo số tiến trình trong sandbox | AI-TH |
| Phân tích | Đọc nhật ký kubelet và nhân của node để xác định sandbox dừng do bộ điều khiển `pids`; suy ra yêu cầu `restartPolicy: Never` | AI-TH |
| Soạn thảo | `docs/spikes/S1.md`; cập nhật ADR-0003, CR-MOD-M1, CR-DOC-04, CR-DOC-05, CR-DOC-06 | AI-TH |
| Lỗi trong script của công cụ | Tham số `kubectl` bị shell phía xa tách lại khi gọi qua `ssh`; dùng `ps` không có trong image; ghi cấu hình kubelet vào thư mục chưa tồn tại làm lần thử giới hạn số tiến trình đầu tiên không có hiệu lực; lệnh tạo pod để thử attach đặt sai vị trí tham số. Các lỗi được phát hiện khi đọc kết quả và sửa trước khi kết luận | AI-TH |

### 4.3. Quá trình làm việc

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 21 | Thực hiện S1 | Script dựng cụm thử, cài gVisor, kiểm thử I1–I8, gắn bộ công cụ, giới hạn số tiến trình, attach; phân tích kết quả từng bước; tổng hợp kết luận và cập nhật thiết kế | S1 đạt; xác nhận exec và attach tương tác bằng tay |
| 22 | Chọn lý do kết thúc và cách xử lý phiên thi khi môi trường bị dừng; hỏi cơ chế cộng giờ thủ công | Đề xuất phương án; rà thiết kế, chỉ ra thiếu cơ chế cộng giờ và thời hạn phiên thi không vượt hạn nộp ban đầu nên bù giờ không có hiệu lực; cập nhật hợp đồng, yêu cầu, ca sử dụng, giao diện, kiểm thử | Chọn `ENVIRONMENT_FAILED`; mở môi trường mới không bù giờ; giảng viên cộng giờ tối đa 30 phút, trợ giảng đề xuất |
| 23 | Yêu cầu tham số như trần cộng giờ do quản trị viên chỉnh, không cố định | Kiểm kê 18 tham số nghiệp vụ của ba module; tách tham số kỹ thuật, bảo mật; đề xuất mỗi module giữ tham số của mình với cùng khuôn API; kỳ thi chép tham số khi lên lịch; thay mức cộng cố định của thời hạn phiên thi bằng `sessionUntil` | Chọn phương án đề xuất cho 3 câu hỏi; hỏi có nên thêm vai trò quản trị cấp cao |
| 24 | Yêu cầu xóa dòng đồng tác giả của công cụ khỏi lịch sử commit; hỏi lại vai trò quản trị cấp cao | Viết lại lịch sử, kiểm tra nội dung từng commit không đổi, nêu ảnh hưởng của việc ghi đè nhánh trên GitHub trước khi đẩy; đổi quy ước commit; phân tích chi phí và lợi ích của vai trò quản trị cấp cao | Đồng ý ghi đè nhánh; giữ một vai trò `ADMIN` |
| 25 | Chọn cách xử lý sĩ số tăng sau khi lên lịch thi; yêu cầu hỏi bằng hộp chọn thay cho văn bản | Thêm thao tác đổi số chỗ đặt trước vào hợp đồng M1, cập nhật yêu cầu, ca sử dụng, giao diện, thiết kế M1 | Chọn tự tăng số chỗ, cảnh báo khi thiếu |
| 26 | Hỏi M2, M3 kiểm thử thế nào trên máy Windows 16 GB; yêu cầu làm chế độ `docker`; yêu cầu giao diện hai ngôn ngữ | Phân tích ba giai đoạn kiểm thử (mock, chế độ `docker`, cụm qua Tailscale); đặc tả, kế hoạch, danh sách việc `specs/001-runtime-docker-mode`; image bộ công cụ và image nền bài lab; cập nhật yêu cầu, hợp đồng, thiết kế giao diện cho hai ngôn ngữ | Duyệt đặc tả; chọn phương án cho 6 câu hỏi |
| 27 | Triển khai chế độ `docker` theo đặc tả đã duyệt | Viết `services/runtime` (API sinh từ hợp đồng, CSDL, outbox, xác thực, trình điều khiển Docker, vòng đời phiên, terminal WebSocket), kiểm thử tích hợp với PostgreSQL, RabbitMQ, Docker thật; job CI; profile `runtime` cho thành viên không cài Go; chạy Schemathesis, phát hiện và sửa 4 chỗ lệch giữa hợp đồng và dịch vụ | Chờ thành viên đọc lại mã |
| 28 | Hỏi chế độ `docker` đã hoàn thành bao nhiêu phần M1; hỏi cơ chế ghi lại lệnh và đầu ra của thí sinh; hỏi khả năng thay container bằng máy ảo; hỏi cách quản lý backlog | Đối chiếu mã với thiết kế M1: phần dùng lại, phần chỉ dùng cho môi trường phát triển, 14 thao tác chưa hiện thực; chỉ ra giới hạn của tái dựng dòng lệnh và đề xuất Runtime Monitoring của gVisor; phân tích điểm mở rộng của giao diện `Driver`; bổ sung Project board và đóng issue đã xong trong script tạo backlog, quy ước quản lý công việc tại CR-DOC-07 | Chọn GitHub Issues kèm Project board; tạm dừng viết mã M1 để tự học |
| 29 | Yêu cầu bật ruleset, xuất cấu hình; yêu cầu làm issue #3, #4 (khung giao diện, hai ngôn ngữ) | Xuất ruleset, phát hiện CODEOWNERS khiến pull request tài liệu của trưởng nhóm không thể được duyệt và giải thích; kiểm chứng Account API của Keycloak trước khi thiết kế; đặc tả, kế hoạch, danh sách việc `specs/002-web-shell`; hiện thực i18n có kiểm tra khóa khi biên dịch, kiểm thử chặn văn bản viết thẳng, menu tài khoản, chế độ màu, trang lỗi; kiểm thử thành phần và trên Chrome thật | Chọn sửa CODEOWNERS; chọn chế độ màu, cách hiển thị lỗi, cách tổ chức pull request; duyệt đặc tả |
| 30 | Nhận xét giao diện thiếu cá tính; gửi một DESIGN.md mẫu; yêu cầu tìm mẫu trên designmd.app, getdesign.md và dựng 2–3 hướng | Đánh giá mẫu được gửi (phông thiếu tiếng Việt, màu không đạt độ tương phản, chỉ có giao diện tối); đọc các DESIGN.md gốc, kiểm tra phông có bộ ký tự tiếng Việt; dựng ba hướng ở chế độ sáng và tối; chuyển hướng được chọn thành token, thành phần, bố cục; kiểm thử độ tương phản phát hiện một màu của bản dựng không đạt | Chọn hướng "Bản vẽ kỹ thuật", đưa vào cùng pull request với #3, #4 |
| 31 | Yêu cầu tệp DESIGN.md; gửi payload JWT hỏi có sai không; hỏi vì sao sinh viên vào được đường dẫn quản trị | Viết DESIGN.md kèm kiểm thử khớp token; rà JWT, tái hiện được việc sinh viên tự đổi tên qua Account API (do quyền `manage-account` cấp ở T1) và giới hạn bằng User Profile; chỉ ra `RequireRole` chưa được gắn, thêm chặn route theo vai trò khai báo trên route | Chọn chỉ quản trị sửa họ tên, email; chọn khung tự chặn route |

## 5. Giai đoạn 3 — Rút gọn kiến trúc M1 và dựng lại kho mã

| Mục | Nội dung |
|---|---|
| Thời gian | Từ 26/10/2026 |
| Người sử dụng công cụ | Trưởng nhóm (`NhatMinh0311`) |
| Phạm vi | Đánh giá khối lượng của M1 và phần nền tảng; chọn kiến trúc chạy phiên; dựng kho mã mới; viết lại tài liệu theo kiến trúc mới |

Bản thiết kế dùng Kubernetes (operator, nhóm môi trường ấm, GitOps) và kết quả thử nghiệm S1 trên k3s ở giai đoạn 1, 2
được lưu trữ ngoài kho mã này, làm tư liệu cho hướng mở rộng lên nhiều máy chủ.

### 5.1. Phần việc của thành viên

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Đánh giá | Nhận định M1 và phần nền tảng có khối lượng kiến thức vượt mức của học phần, trong khi M2, M3 hợp lý | TV-QĐ |
| Định hướng | Yêu cầu cắt giảm hoặc chuyển giải pháp ở M1, chấp nhận đánh đổi hiệu năng và một phần bảo mật, giữ nguyên nghiệp vụ | TV-QĐ |
| Quyết định | Chọn kiến trúc, mức học, hạ tầng, cách triển khai, mục tiêu khôi phục dữ liệu; chọn dựng kho mã mới (mục 5.2) | TV-QĐ |

### 5.2. Quyết định của thành viên

| Câu hỏi | Phương án được chọn | Phương án khác |
|---|---|---|
| Kiến trúc chạy phiên | Container Docker với gVisor trên máy phiên riêng, một dịch vụ `runtime-api` | k3s và operator; k3s không dùng operator |
| Mức học công nghệ của người phụ trách M1 | Go và RabbitMQ ở mức đọc hiểu mã, PostgreSQL học đầy đủ | Học tới mức tự viết mã |
| Bản thiết kế cũ | Sao lưu nguyên trạng, dựng kho mã mới | Sửa tiếp trên kho mã cũ |
| Kho mã cũ trên GitHub | Đổi tên, chuyển riêng tư, lưu trữ chỉ đọc | Giữ công khai; xóa |
| Lịch sử khởi tạo kho mã mới | Vài commit theo khối, sau đó mọi thay đổi qua pull request | Một commit; từng khối qua pull request |
| Số máy ảo | Hai: máy nền tảng và máy phiên | Một máy ảo |
| Cách triển khai | Script chạy tay, CI chỉ build image | CI tự triển khai qua SSH |
| Mục tiêu khôi phục dữ liệu | `pg_dump` mỗi giờ, RPO ≤ 1 giờ | Lưu WAL liên tục; `pg_dump` mỗi ngày |

### 5.3. Phần việc của công cụ

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Phân tích | Ước lượng giờ học theo từng phương án; chỉ ra phần lớn chức năng của M1 đã có trong trình điều khiển Docker; phân tích đánh đổi bảo mật khi bỏ lớp chính sách của Kubernetes | AI-ĐX |
| Sao lưu | Sao lưu kho mã cũ (bản sao thư mục, git bundle), issue, nhãn, milestone, ruleset, project board | AI-TH |
| Dựng kho mã | Chép các phần dùng lại, sửa phần nhắc tới Kubernetes trong hợp đồng, mã và cấu hình; chỉ giữ trình điều khiển `docker`; chạy lint hợp đồng và toàn bộ kiểm thử Go | AI-TH |
| Soạn thảo | Thiết kế M1 phiên bản mới; ADR-0002, 0003, 0006–0009, 0012 mới; viết lại CR-DOC-01, 02, 04, 05, 06 và các tham chiếu trong tài liệu khác | AI-TH |
| Phát hiện vấn đề thiết kế | Giới hạn bộ nhớ của Docker áp dụng cho cả sandbox gVisor, cần cộng chi phí sandbox vào giới hạn; thao tác sao chép tệp của Docker không chắc hiện ra trong sandbox, chuyển sang ghi qua exec `tar`; mạng `internal` của phiên vẫn tới được địa chỉ của máy phiên, cần tường lửa trên `cr-lab` (kiểm thử I13) | AI-TH |

### 5.4. Quá trình làm việc

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 32 | Hỏi cần học gì tiếp cho S2–S5; nhận định M1 quá nặng so với học phần; hỏi cách chia để phát triển tiếp ở các học phần sau | Lập danh mục học theo từng thử nghiệm; đề xuất phân kỳ theo học phần; ước lượng giờ học từng phương án | Yêu cầu cắt giảm thêm bằng giải pháp khác |
| 33 | Yêu cầu cắt giảm hoặc chuyển giải pháp ở M1, giữ nghiệp vụ | Đề xuất Docker và gVisor trên máy phiên riêng dựa trên trình điều khiển đã có; bảng đánh đổi hiệu năng, bảo mật; so sánh mức học | Chọn phương án; yêu cầu sao lưu và dựng kho mã mới |
| 34 | Dựng kho mã mới | Sao lưu; dựng kho mã theo khối; hỏi số máy ảo, cách triển khai, mục tiêu khôi phục; viết lại tài liệu | Chọn hai máy ảo, script triển khai, `pg_dump` mỗi giờ |
| 35 | Hỏi Spec Kit là gì; đề nghị để mỗi thành viên tự khởi tạo Spec Kit, thêm bước vào hướng dẫn đóng góp | Giải thích quy trình theo đặc tả; đọc tài liệu và mã nguồn Spec Kit 1.2.3 để xác định tệp được sinh, thứ tự ưu tiên mẫu, việc giữ nguyên hiến pháp khi khởi tạo lại; viết hiến pháp, mẫu đặc tả, kế hoạch, danh sách việc bằng tiếng Việt, bước cài đặt | Chọn để thành viên tự khởi tạo, kho mã giữ hiến pháp và mẫu dùng chung |
| 36 | Yêu cầu lộ trình gửi các thành viên dạng ma trận theo tuần; hỏi vì sao lộ trình mới khác CR-DOC-06 | Lập ma trận theo từng issue, mốc, phụ thuộc giữa module, điểm kiểm tra cuối tuần; đối chiếu và chỉ ra bảng trong CR-DOC-06 giữ khung tuần của bản thiết kế dùng Kubernetes, không khớp thời lượng học của người phụ trách M1 và milestone của issue | Yêu cầu cập nhật CR-DOC-06 theo lộ trình mới |
| 37 | Hỏi kiến trúc client–server của Docker và cổng TCP của Docker Engine; yêu cầu thực hiện S1, tự gõ lệnh theo hướng dẫn; hỏi cách cô lập `cr-lab` khỏi máy vật lý và cách dùng chung kết nối SSH | Giải thích Docker Engine API qua unix socket, lý do không mở cổng TCP; viết script dựng máy ảo và cloud-init; hướng dẫn từng chặng thử nghiệm và giải thích kết quả; kiểm tra thêm trên máy phiên, phát hiện moby client không hỗ trợ `ssh://`, dữ liệu nằm ở `/var/lib/containerd`, lớp ghi không giới hạn dung lượng, `docker cp` không thấy lớp ghi của gVisor, terminal thiếu tên `/dev/pts`; đo độ trễ khi dùng chung kết nối SSH; đề xuất ba mức cô lập `cr-lab` | Chọn xóa máy ảo cũ và dựng lại theo CR-DOC-04, đặt script trong `infra/`, tự chạy lệnh; chọn giới hạn lớp ghi 1 GiB mỗi phiên với đĩa riêng 60 GB; việc cô lập `cr-lab` khỏi máy vật lý chưa quyết định |
| 38 | Hỏi cách chạy dịch vụ trong môi trường không có `systemd`; yêu cầu sửa hợp đồng ngay vì hai thành viên có hạn 01/11 | Giảng cơ chế PID 1, `cron`, tách tiến trình; đo trên máy và phát hiện dockerd cắt luồng của lệnh exec sau 2 giây, luồng exec không có TTY phải tách bằng `stdcopy`, mã 126 và 127 là lỗi đặc tả bài lab, môi trường chạy giờ UTC; soạn mục 4.7 của CR-DOC-03, BR-M1.29, BR-M1.30 | Chọn sửa hợp đồng bằng một thay đổi riêng; chọn cưỡng chế quy tắc bộ mô tả tệp bằng lớp bọc của M1; chọn coi mã 126 và 127 là lỗi hệ thống |
| 39 | Hỏi khác biệt giữa các tệp giao diện của bộ điều khiển `pids`; yêu cầu giảng lại phần giới hạn số tiến trình | Giảng cách đếm tác vụ, luồng và tiến trình chưa được thu dọn; đo trên máy và phát hiện phép đo bằng lệnh exec tự cộng vào số đếm, lệnh kiểm tra có đường ống treo theo tuổi tiến trình nền, 58 tiến trình chưa được thu dọn chiếm vĩnh viễn hạn mức khi PID 1 không thu dọn; đề xuất đặt tiến trình khởi tạo trong trình điều khiển | Chọn cưỡng chế bằng mã của M1 thay vì chỉ yêu cầu trong đặc tả image |
| 43 | Yêu cầu duyệt pull request thiết kế M3 qua các lần sửa | Đối chiếu tên sự kiện, operation, mã lỗi, biến môi trường của tài liệu với `contracts/`, CR-DOC-03 và mã khung; phát hiện đổi giờ kỳ thi không thực hiện được vì hợp đồng của M1 không có thao tác đổi khung giờ và `reservation_ref` là khóa duy nhất; soạn nhận xét duyệt, sửa `resizeReservation` (runtime-api 1.2.0), BR-M1.32 | Chọn để M1 mở rộng `resizeReservation` thay vì để M3 tạo lại đặt trước; chọn chỉ cho đổi khung giờ trước khi bắt đầu giữ chỗ |
| 47 | Yêu cầu thực hiện S4, tự gõ lệnh phần cơ chế theo hướng dẫn | Viết script kết xuất biến thể và giả lập kiểm thử xuất bản với các cờ của trình điều khiển cộng `runsc`; chạy bốn bài mẫu với 5 seed, phát hiện image thiếu `busybox`, `setup` che lỗi giữa chừng, `pkill -f` và `pgrep -f` tự khớp lời giải, tham số trùng nhóm hệ thống; hướng dẫn các thí nghiệm tiến trình khởi tạo, tiến trình nền, bộ mô tả tệp, socket, giới hạn số tác vụ, `NET_ADMIN`, `ping`; bật nhật ký gỡ lỗi của `runsc` và xác định Sentry dừng khi systrap không tạo được luồng; soạn báo cáo S4 và sửa tài liệu liên quan | Chọn cài BusyBox vào image nền; chọn chạy `setup` với `sh -e`; chọn giữ giới hạn 512 tác vụ và sửa tài liệu; chọn chỉ dọn nhóm tiến trình của lệnh kiểm tra; chọn đưa tường lửa và `ping` ra ngoài MVP |

### 5.5. Các lần điều chỉnh hướng

| Đề xuất ban đầu của công cụ | Điều chỉnh của thành viên |
|---|---|
| Phân kỳ theo học phần nhưng giữ k3s và operator ở học phần đầu | Cắt giảm thêm: bỏ Kubernetes ở học phần đầu, chấp nhận đánh đổi hiệu năng và một phần bảo mật |
| Sửa tài liệu trên kho mã cũ, gắn tag cho bản thiết kế cũ | Dựng kho mã mới cho gọn, lịch sử commit thưa hơn |

## 6. Giai đoạn 4 — Thiết kế chi tiết các module

| Mục | Nội dung |
|---|---|
| Thời gian | 04/11/2026 – 12/11/2026 |
| Người sử dụng công cụ | Thành viên phụ trách M3 (`quanpva62`) |
| Phạm vi | Xây dựng và hiệu đính tài liệu thiết kế chi tiết module M3 (`docs/modules/m3-learning.md`) theo mẫu chuẩn `docs/modules/_mau.md` cho Issue #39 |

### 6.1. Phần việc của thành viên

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Bám sát lộ trình | Đặt bài toán hoàn thành tài liệu thiết kế module M3 để kịp tiến độ merge trong Tuần 2 theo bảng kiểm tra cuối tuần của nhóm | TV-QĐ |
| Định hướng thiết kế | Yêu cầu thiết kế bám sát các yêu cầu L01–L16 tại CR-DOC-01, các ca sử dụng tại CR-DOC-10, bảo đảm kiến trúc 4 tầng của Spring Boot và tích hợp với `crucible-platform` | TV-QĐ |
| Duyệt tài liệu | Đọc duyệt sơ đồ ERD, máy trạng thái kỳ thi, bảng 26 quy tắc nghiệp vụ `BR-M3.01` đến `BR-M3.26`, bảng ánh xạ kiểm thử và cấu hình | TV-QĐ |

### 6.2. Phần việc của công cụ

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Rà soát yêu cầu | Tổng hợp toàn bộ tiêu chí chấp nhận `AC-L1.1`–`AC-L3.5`, `AC-P1.*`, `AC-P2.*` và các quy tắc nghiệp vụ liên quan đến M3 từ CR-DOC-01, 02, 03, 10, 11 | AI-TH |
| Thiết kế dữ liệu & trạng thái | Xây dựng sơ đồ ERD Mermaid chi tiết cho CSDL `learning` (15 bảng nghiệp vụ và tham số, cùng bảng `outbox`, `inbox`, `email_outbox`, `shedlock`); xây dựng máy trạng thái vòng đời kỳ thi và luồng bù giờ/cộng giờ thi | AI-TH |
| Quy tắc nghiệp vụ | Hệ thống hóa 26 quy tắc nghiệp vụ `BR-M3.01`–`BR-M3.26` gắn mã rõ ràng; đối chiếu khớp 100% sự kiện tại `contracts/events.asyncapi.yaml`, operation của M1/M2 tại `contracts/runtime-api.yaml`, `contracts/content-api.yaml` và biến môi trường tại `application.yaml` | AI-TH |
| Soạn thảo tài liệu | Soạn thảo và hiệu đính tệp `docs/modules/m3-learning.md` theo đúng cấu trúc mẫu `docs/modules/_mau.md` và mã màn hình tại CR-DOC-11 | AI-TH |

### 6.3. Quá trình làm việc

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 40 | Rà soát lộ trình cá nhân, kiểm tra các việc cần làm của Tuần 1 và yêu cầu thực hiện Issue #39 (Tài liệu thiết kế M3) | Phân tích lộ trình từ hình ảnh và văn bản; tạo nhánh `docs/m3-thiet-ke-module`; soạn thảo bản đầu tài liệu thiết kế `docs/modules/m3-learning.md` gồm 11 mục; cập nhật nhật ký AI | Chưa đạt ở phần khớp hợp đồng đã merge và mô hình dữ liệu lượt làm bài khi trưởng nhóm duyệt PR |
| 41 | Gửi nhận xét duyệt PR của trưởng nhóm: lệch tên sự kiện AsyncAPI, nhầm trách nhiệm thu hồi phiên, sai giá trị `feedback_mode`, sai đường dẫn `/v1/settings`, lệch biến môi trường `application.yaml`, thiếu bảng lượt làm bài và cột chốt tham số kỳ thi, lệch mã màn hình CR-DOC-11 | Đọc lại `contracts/events.asyncapi.yaml`, `contracts/content-api.yaml`, `contracts/runtime-api.yaml`, CR-DOC-03 mục 3, CR-DOC-11 và `services/learning/src/main/resources/application.yaml`; cập nhật toàn bộ mục 3, 4, 5, 6, 7, 8, 9, 10, 11 của `docs/modules/m3-learning.md` (phiên bản 1.1) | Trưởng nhóm ghi nhận phần lớn đã đạt, còn 5 điểm tinh chỉnh về đổi giờ, tiền tố Ref phòng chờ, điều kiện ENDED, mốc bù giờ và giảm sĩ số |
| 42 | Gửi nhận xét lần 2: đổi giờ thi qua một thao tác resizeReservation, tiền tố Ref của phòng chờ đổi thành lobby:<id>, điều kiện chuyển ENDED (AND), mốc bù giờ theo thuộc tính time của CloudEvent, xử lý các trường hợp giảm sĩ số đặt trước, đổi tên Giai đoạn 4 | Hiệu chỉnh m3-learning.md mục 3.1, 4.1, 4.2, 4.3, 5, 6, 9.2; cập nhật nhật ký AI đổi tên giai đoạn và thêm vòng 42 | Đạt toàn bộ nhận xét |

### 6.4. Các lần điều chỉnh hướng

| Đề xuất ban đầu của công cụ | Điều chỉnh của thành viên |
|---|---|
| Tự đặt tên các sự kiện `learning.exam.scheduled/started/ended/published`, `runtime.session.ended`, `content.attempt.scored/submitted` | Đối chiếu đúng `contracts/events.asyncapi.yaml`: M3 chỉ phát `learning.exam.closed` và nhận 10 sự kiện chuẩn từ M1, M2 (`runtime.session.lost`, `runtime.session.terminated`, `runtime.terminal.connected`, `runtime.terminal.input-line`, `runtime.recording.available`, `content.lab.published`, `content.attempt.step-checked`, `content.attempt.resumed`, `content.attempt.graded`) |
| Để M3 gọi trực tiếp `DELETE /sessions/{id}` sang M1 khi hết giờ hoặc nộp bài sớm | Bỏ lời gọi trực tiếp sang M1 vì M3 không có scope `runtime.sessions.write`; M3 chỉ gọi `submitAttempt` của M2 và M2 chịu trách nhiệm chấm cuối, kết thúc phiên |
| Không có bảng lượt làm bài phía M3 và thiếu các cột chốt tham số `exam.*` trên bảng `exams` | Bổ sung bảng `learning_attempts`, bảng `published_labs`, các cột chốt tham số `exam.*`, trạng thái đề xuất cộng giờ của trợ giảng (`PENDING`, `APPROVED`, `REJECTED`, `EXPIRED`) và tài khoản hạn mức lớp `class:<id>` |
| Đánh số lại mã màn hình của M3 trùng với màn hình của M2 (`SCR-23`–`SCR-25`) | Dùng đúng mã màn hình tại CR-DOC-11 (`SCR-02`, `SCR-10`–`SCR-14`, `SCR-20`–`SCR-22`, `SCR-26`–`SCR-30`, `SCR-42`) |
| Đổi giờ kỳ thi bằng tạo đặt trước mới rồi hủy đặt trước cũ | Sửa thành một lời gọi `resizeReservation` với `startsAt`, `endsAt` mới (chờ PR hợp đồng của M1), giữ giờ cũ và gợi ý khung giờ nếu bị từ chối |
| Dùng tiền tố `waiting-room:<examId>` cho ngữ cảnh kiểm tra kết nối | Đổi thành `lobby:<examId>` để thỏa mãn mẫu biểu thức chính quy `Ref` (`^[a-z]+:...`) trong `content-api.yaml` |
| Điều kiện chuyển kỳ thi sang `ENDED` ghi là "hoặc" giữa hết giờ và nộp bài | Đổi thành "VÀ" (`now >= end_time` VÀ mọi lượt thi đã nộp) để không đóng đặt trước sớm khi còn thí sinh được bù giờ |
| Dùng `now - lost_at` hoặc `resumedAt` khi tính thời gian gián đoạn bù giờ | Dùng thuộc tính `time` của CloudEvent `content.attempt.resumed` (`event.time - lost_at`) để không phụ thuộc độ trễ xử lý |

## 7. Giai đoạn 5 — Hiện thực các module

Giai đoạn hiện thực các tính năng của từng module theo đặc tả Spec Kit đã duyệt.

### 7.1. Bối cảnh và mục tiêu

- **Mã tính năng:** M3-01 (Issue #40 — Quản lý lớp học, hạn mức lớp và nhập danh sách sinh viên CSV); M3-02 (Issue #41 — Lộ trình luyện tập, điều kiện tiên quyết và bắt đầu bài qua `content-api`).
- **Yêu cầu:** `specs/003-m3-lop-hoc/`, `specs/004-m3-lo-trinh/`, CR-MOD-M3 mục 3, 4, 5, 6.
- **Phạm vi mã:** `services/learning`, `web/src/modules/learning`.

### 7.2. Phần việc của công cụ

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Đặc tả & Sinh mã | Viết `services/learning/api/openapi.yaml` và cấu hình sinh interface controller (`ClassesApi`, `LearningPathsApi`) cùng kiểu dữ liệu frontend (`learning.ts`, `learningApi`) | AI-TH |
| CSDL Flyway | Viết migration `V2__classes_and_members.sql` (`classes`, `class_members`) và `V3__learning_paths_and_attempts.sql` (`published_labs`, `learning_paths`, `learning_path_items`, `learning_attempts`) | AI-TH |
| Miền & Ứng dụng | Hiện thực `ClassService` (tích hợp `putQuotaAccount` bên M1 theo `BR-M3.26`), `CsvImportService` (`BOMInputStream`), `UserAutoEnrollFilter`, `LearningPathService` (kiểm tra tiên quyết `BR-M3.01` trả `403 PREREQUISITE_NOT_MET`, gọi `AttemptsApi.createAttempt` sang M2), `ContentEventHandlerService` & `ContentEventsListener` (`InboxGuard`) | AI-TH |
| REST API | Hiện thực `ClassController`, `LearningPathController`, `AssignmentController` và `NotificationController`, kiểm tra quyền trên mọi endpoint, trả lỗi RFC 9457 kèm `traceId`, bắt `DataIntegrityViolationException` trả 409 | AI-TH |
| Kiểm thử Backend | Viết kiểm thử `ClassControllerTest`, `ClassServiceTest`, `CsvImportServiceTest`, `UserAutoEnrollServiceTest`, `ClassIntegrationTest`, `LearningPathServiceTest`, `LearningPathControllerTest`, `ContentEventHandlerServiceTest`, `LearningPathIntegrationTest`, `AssignmentScoringTest`, `AssignmentControllerTest`, `AssignmentDeadlineTest`, `AssignmentConcurrencyTest`, `AssignmentCapacityWarningTest`, `NotificationTemplateRendererTest`, `NotificationControllerTest`, `NotificationIntegrationTest` | AI-TH |
| Giao diện Web | Xây dựng `ClassListPage`, `ClassDetailPage`, `CsvImportModal`, `LearningPathTab`, `AssignmentsTab`, `NotificationsPage` thuộc `SCR-02`, `SCR-21`, `SCR-22` (giảng viên) và `SCR-11` (sinh viên) theo `DESIGN.md`, dùng `learningApi` và `ProblemAlert` | AI-TH |
| Bản địa hóa | Chuẩn hóa toàn bộ nhãn, thông báo và mã lỗi sang `web/src/locales/{vi,en}/learning.json`, vượt qua kiểm tra AST tĩnh của `locales.test.ts` | AI-TH |

### 7.3. Quá trình làm việc

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 44 | Hiện thực Issue #40 trên nhánh `feat/m3-lop-hoc-csv` theo danh sách việc `specs/003-m3-lop-hoc/tasks.md` | Viết mã backend và frontend bản đầu, kiểm thử đơn vị, sửa đường dẫn `/v1/classes`, sửa vi phạm văn bản thô theo AST của Vitest `locales.test.ts` | Trưởng nhóm review PR yêu cầu bổ sung `putQuotaAccount`, `openapi.yaml`, phân quyền tạo lớp/xem trước CSV, xử lý BOM UTF-8, `UserAutoEnrollFilter`, `traceId` và `learningApi` |
| 45 | Gửi nhận xét review PR của trưởng nhóm (6 mục: phân quyền, `putQuotaAccount` & `lead_instructor_id`, khớp thiết kế CR-MOD-M3 & `openapi.yaml`, xử lý BOM UTF-8 / filter tự gắn lớp / `traceId` / 409 khi trùng đồng thời, dùng `learningApi` & sửa mã màn hình `SCR-21`/`SCR-11`, đổi tên Giai đoạn 5) | Viết `services/learning/api/openapi.yaml`, sinh `ClassesApi` và `learningApi`; cập nhật `V2__classes_and_members.sql`; tích hợp `QuotaApi.putQuotaAccount`; bọc `BOMInputStream`; thêm `UserAutoEnrollFilter`; bổ sung `traceId` và các ca kiểm thử 403/422/BOM; cập nhật giao diện và tài liệu | Trưởng nhóm chạy kiểm thử tích hợp với PostgreSQL 18.6 và gửi nhận xét vòng 2 |
| 46 | Gửi nhận xét review vòng 2 của trưởng nhóm: trả `404` cho người ngoài lớp; bỏ cache tự gắn lớp, đồng bộ `locale` và thêm chỉ mục `uk_class_member_user`; kế thừa `ResponseEntityExceptionHandler`, cấu hình multipart 2 MB (`413 PAYLOAD_TOO_LARGE`), tách `TraceContextFilter` theo W3C `traceparent`; cập nhật dòng trùng mã SV, hỗ trợ `skipErrors`, dấu `;`, mã lỗi theo dòng; hiển thị trần hạn mức giảng viên (`getQuotaAccount`), kiểm thử tích hợp `TestcontainersConfiguration` và hộp thoại xác nhận trên giao diện | Bổ sung `TraceContextFilter`, bỏ cache trong `UserAutoEnrollService`, thêm `uk_class_member_user` vào `V2__classes_and_members.sql`; nâng cấp `GlobalExceptionHandler` kế thừa `ResponseEntityExceptionHandler`; cập nhật `ClassService` (`404` người ngoài lớp, `getQuotaAccount`, lọc mã lỗi M1 qua `JsonMapper`, truy vấn đếm thành viên) và `CsvImportService` (cập nhật dòng trùng `student_id`, `skipErrors`, dấu `;`, mã lỗi theo dòng); cập nhật `ClassListPage`, `ClassDetailPage`, `CsvImportModal`, khóa dịch `vi`/`en` và viết `ClassIntegrationTest` với Testcontainers PostgreSQL 18.6 | Toàn bộ nhận xét vòng 2 đạt (47/47 kiểm thử trên CI), trưởng nhóm phát hiện `countNewlinesBefore` có độ phức tạp bậc hai khi tệp gần 2 MB |
| 48 | Gửi nhận xét review vòng 3 của trưởng nhóm: tối ưu đếm số dòng CSV tuyến tính $O(N)$ cho tệp gần 2 MB; tách mã lỗi cấp tệp (`CSV_EMPTY`, `CSV_HEADER_INVALID`, `CSV_MALFORMED`, `CSV_HAS_ROW_ERRORS`); kiểm tra kích thước tệp trước khi gửi và dịch tên trường lỗi trong `CsvImportModal`; đổi log `getQuotaAccount` sang `WARN` | Đổi `countNewlinesBefore` sang `countNewlinesBetween` đếm tăng dần từ vị trí bản ghi trước ($O(N)$); bổ sung các mã lỗi CSV cấp tệp vào `CsvImportService`, `ClassController`, `CR-DOC-03` mục 3.4 và khóa dịch `vi`/`en`; cập nhật `CsvImportModal` kiểm tra giới hạn 2 MB phía trình duyệt và dịch tên cột lỗi; đổi log `populateInstructorQuota` sang `WARN`; thêm kiểm thử hiệu năng tệp CSV ~1,9 MB (65.000 dòng) chạy trong < 1,5 giây | Đạt toàn bộ nhận xét, kiểm thử đơn vị và tích hợp xanh |
| 49 | Hiện thực Issue #41 (Lộ trình luyện tập, điều kiện tiên quyết, bắt đầu bài qua `content-api`) trên nhánh `feat/m3-lo-trinh` và rà soát theo chuẩn review PR #56 trước khi mở PR | Soạn `specs/004-m3-lo-trinh/` (`spec.md`, `plan.md`, `tasks.md`); tạo `V3__learning_paths_and_attempts.sql`; mở rộng `openapi.yaml` thêm tag `learning-paths`; hiện thực `LearningPathService` (`BR-M3.01`, `AC-L1.1`, khóa dòng `FOR UPDATE`, bảo toàn `id` chặng khi cập nhật/đổi thứ tự, gọi `AttemptsApi.createAttempt`), `ContentEventHandlerService`, `ContentEventsListener` (`InboxGuard`), `LearningPathController`, giao diện `LearningPathTab` (kèm `ProblemAlert`, quyền xem tiến độ cho trợ giảng, sắp xếp chặng), kiểm thử `LearningPathTab.test.tsx` và kiểm thử tích hợp `LearningPathIntegrationTest` (Testcontainers PostgreSQL 18.6 & RabbitMQ 4.3) | Trưởng nhóm gửi nhận xét PR #57 gồm 3 điểm cần sửa và 6 khuyến nghị |
| 50 | Gửi nhận xét review PR #57 (9 điểm: đếm `steps_passed` theo `stepId` JSONB, chặn `ADMIN` tạo lượt luyện tập, từ chối 422 bài lab không tồn tại/tách gọi M2 ngoài transaction, chuyển tiếp `Idempotency-Key`, không đoán mã lỗi M2 thiếu `code`, ghi `WARN` kèm `attemptId` để đối soát, ẩn tiến độ lớp với sinh viên, kiểm tra `minScore <= maxScore`, không sinh UUID giả khi thiếu `attemptId`) | Rebase `feat/m3-lo-trinh` lên `origin/main` sau PR #58; bổ sung cột `step_results JSONB` vào `V3__learning_paths_and_attempts.sql` và `LearningAttemptEntity`; cập nhật `openapi.yaml`, `ContentEventHandlerService`, `LearningPathService`, `LearningPathController`, `learningPathApi.ts`, `LearningPathTab.tsx` và bổ sung bộ kiểm thử đơn vị, tích hợp và Vitest phủ đủ 9 điểm nhận xét | PR #57 đã duyệt và merge vào `main` |
| 55 | Hiện thực Issue #42 (Bài tập có thời hạn, chính sách nộp muộn, gia hạn riêng, cảnh báo tải cao điểm) trên nhánh `feat/m3-bai-tap`; xác nhận 3 điểm làm rõ nghiệp vụ về công thức trừ bài tập chồng lấn, mã HTTP `202 Accepted` cho cảnh báo tải và cơ chế cập nhật gia hạn + `effective_deadline`; rà soát trước PR theo toàn bộ tiêu chí review PR #57 | Soạn `specs/007-m3-bai-tap/` (`spec.md`, `plan.md`, `tasks.md`); tạo `V4__assignments_and_extensions.sql` (kèm `shedlock`); bổ sung ShedLock và 5 endpoint tag `assignments` trong `openapi.yaml`; hiện thực `AssignmentScoringPolicy`, `AssignmentService` (`BR-M3.02`–`BR-M3.04`, `BR-M3.06`, chặn `ADMIN` tạo lượt 403, tách gọi M1/M2 ngoài giao dịch ghi và trả 422 cho `labId` không tồn tại, chuyển tiếp `Idempotency-Key`, không đoán mã lỗi M2 thiếu `code`, ghi `WARN` đối soát, ẩn tiến độ lớp với sinh viên), `AutoSubmitAssignmentsTask`, mở rộng `ContentEventHandlerService`, giao diện `AssignmentsTab` (`SCR-11`, `SCR-22`) và bộ kiểm thử đơn vị, tích hợp đồng thời 10 luồng, tích hợp cảnh báo tải và Vitest | Trưởng nhóm review PR #61 gồm 3 điểm cần sửa và 3 điểm nên sửa |
| 56 | Gửi nhận xét review PR #61 vòng 1 (6 điểm, chọn phương án A `max(extended_due_at, due_at)`) và vòng 2 (2 điểm: lưu `idempotency_key` tra cứu trước `max_attempts`/hạn cuối cho `maxAttempts = 1`, chặn `min(submitted_at ?? graded_at, effective_deadline)` khi `content.attempt.graded` đến trước `AutoSubmitAssignmentsTask`) | Rebase lên `origin/main` sau PR #60, #63, #64; đổi `specs/005-m3-bai-tap` thành `specs/007-m3-bai-tap`; thêm cột `idempotency_key` (chỉ mục duy nhất một phần theo `user_id`) vào `V4__assignments_and_extensions.sql`, `LearningAttemptEntity`, `LearningAttemptRepository`; tra cứu `idempotency_key` trước kiểm tra hạn/lượt trong `AssignmentService` và `LearningPathService` (trả `422 IDEMPOTENCY_KEY_REUSED` khi khác ngữ cảnh); chặn `min(submitted_at ?? graded_at, effective_deadline)` trong `ContentEventHandlerService.applyAssignmentLatePenalty`; đổi `computeBaseDueAt` sang `max(extended_due_at, due_at)` và cập nhật `CR-MOD-M3` bản 1.5; bổ sung ghi chú trên `AssignmentsTab` (`vi`/`en`) và bộ kiểm thử đơn vị, tích hợp đầy đủ | PR #61 đã duyệt và merge vào `main` |
| 57 | Hiện thực Issue #43 và #44 (Thông báo trong ứng dụng `SCR-02`, hàng đợi email outbox và mẫu song ngữ `vi`/`en` theo `locale`) trên nhánh `feat/m3-thong-bao` | Soạn `specs/020-m3-thong-bao/` (`spec.md`, `plan.md`, `tasks.md`); thêm `spring-boot-starter-mail` và cấu hình Mailpit; tạo `V5__notifications_and_email_outbox.sql`; mở rộng `openapi.yaml` thêm tag `notifications`; hiện thực `NotificationTemplateRenderer` cho 14 loại sự kiện `vi`/`en` (`AC-P2.4`, `BR-M3.24`), `NotificationService`, `NotificationController`, `EmailOutboxSenderTask` (ShedLock + retry), `DeadlineReminderTask` (nhắc hạn 24h chống trùng qua `dedup_key`), tích hợp vào `AssignmentService`, trang `NotificationsPage` (`SCR-02`) và bộ kiểm thử đơn vị, Testcontainers và Vitest | PR #90 đã merge vào `main` |
| 58 | Hiện thực Issue #45 (Kỳ thi: lên lịch có đặt trước, phòng chờ, vào thi, nộp tự động, bù giờ, cộng giờ) trên nhánh `feat/m3-lich-thi` | Soạn `specs/021-m3-lich-thi/` (`spec.md`, `plan.md`, `tasks.md`); tạo `V6__exams_and_time_adjustments.sql` (kèm bảng `settings` 5 tham số mặc định); mở rộng `openapi.yaml` thêm tag `exams` (12 endpoint) và trường mở rộng `capacity`/`suggestedWindows` trong `Problem`; hiện thực `ExamSchedulingService`, `ExamReservationSyncService` (đồng bộ tăng/giảm sĩ số từ CSV & xóa thành viên, `warmImages` & `warmCapabilities`), `ExamParticipationService` (phòng chờ `lobby:<id>`, vào thi `sessionUntil`, nộp sớm, cộng giờ & đề xuất trợ giảng), `ExamLifecycleTask`, `AutoSubmitExamsTask` (phát `learning.exam.closed` qua outbox), `RuntimeEventsListener` & `RuntimeEventHandlerService` (`runtime.session.lost`/`terminated`), mở rộng `ContentEventHandlerService` bù giờ `event.time - lost_at`, giao diện `ExamsTab` (`SCR-26`) & `ExamLobbyPage` (`SCR-13`, xác nhận nộp 2 bước) và bộ kiểm thử đơn vị, Testcontainers, Vitest | Đạt toàn bộ kiểm thử cục bộ, sẵn sàng mở PR |
| 59 | Hiện thực Issue #46 (Tham số hệ thống M3 `/v1/settings`, `/v1/settings/{key}`, `/v1/settings/{key}/history`) trên nhánh `feat/m3-tham-so` theo phương án A (tách phần nối `web/src/shell/settings/settingsApi.ts` sang PR riêng) | Soạn `specs/022-m3-tham-so/` (`spec.md`, `plan.md`, `tasks.md`); tạo `V7__settings_history.sql`; mở rộng `openapi.yaml` thêm tag `settings` theo khuôn chung `CR-DOC-03` mục 3.6; hiện thực `SettingDefinition`, `SettingHistoryEntity`, `SettingHistoryRepository`, `SettingsService` (`ADMIN`-only `403`, khóa lạ `404`, ngoài khoảng/số thập phân `422 SETTING_OUT_OF_RANGE`, không ghi lịch sử khi giá trị không đổi), `SettingsController` và bộ kiểm thử `SettingsControllerTest`, `SettingsIntegrationTest` | PR #119 đã merge vào `main` |
| 60 | Hiện thực Issue #47 (Giám sát kỳ thi `SCR-27`, xem trực tiếp terminal chỉ đọc và phát lại bản ghi `SCR-28`) trên nhánh `feat/m3-giam-sat` | Soạn `specs/023-m3-giam-sat/` (`spec.md`, `plan.md`, `tasks.md`); mở rộng `openapi.yaml` thêm `GET /v1/exams/{examId}/monitor`, `POST /v1/exams/{examId}/participants/{userId}/view-ticket`, `GET /v1/attempts/{attemptId}/recording`; bổ sung binding & xử lý `runtime.session.resource-alert` (`BR-M3.15`) và `runtime.recording.available` (`L08`) trong `RuntimeEventsListener` & `RuntimeEventHandlerService`; hiện thực `ExamMonitoringService` (`BR-M3.11`, `BR-M3.14`, `BR-M3.15`) và `ExamController`; xây dựng `ExamMonitorPage` (`SCR-27`, tự làm mới 10 giây, cảnh báo CPU, thanh duyệt đề xuất cộng giờ) và `ExamSessionViewerModal` (`SCR-28`, xem trực tiếp `@xterm/xterm` chỉ đọc & phát lại `asciinema-player`), khóa dịch `vi`/`en` và bộ kiểm thử `ExamMonitoringServiceTest`, `ExamMonitoringIntegrationTest`, `ExamMonitorPage.test.tsx` | PR #120 đã merge vào `main` |
| 61 | Hiện thực Issue #48 (Tín hiệu gian lận, biên bản xử lý, công bố điểm, phúc khảo và bảng điểm xuất CSV) trên nhánh `feat/m3-gian-lan-bang-diem` | Soạn `specs/024-m3-gian-lan-bang-diem/` (`spec.md`, `plan.md`, `tasks.md`); tạo `V8__cheating_incidents_regrades.sql`; mở rộng `openapi.yaml` (bản `0.8.0`, 9 endpoint `integrity` & `gradebook`); hiện thực `CheatingDetectionService` (`VARIANT_LEAK`, `LARGE_PASTE`, `COMMAND_SIMILARITY`, `DUAL_IP`), `IntegrityAndRegradeService` (công bố điểm, đề xuất/quyết định biên bản `VOIDED` gọi `adjustScore`, gửi/góp ý/quyết định phúc khảo `409 REGRADE_NOT_ALLOWED`), `GradebookService` (bảng điểm + CSV UTF-8 BOM), `IntegrityController`, `GradebookController`; xây dựng giao diện `ExamIntegrityPage` (`SCR-29`), `GradebookTab` (`SCR-30`), `ExamResultPage` (`SCR-14`), khóa dịch `vi`/`en` và bộ kiểm thử đơn vị, Testcontainers, Vitest | Đạt toàn bộ kiểm thử cục bộ, sẵn sàng mở PR |

### 7.4. M1: phiên chạy bằng gVisor (Issue #13)

- **Yêu cầu:** `specs/005-runtime-gvisor/`; CR-MOD-M1 mục 3, 5.3, 6; BR-M1.15, BR-M1.29, BR-M1.30; thử nghiệm S1, S4.
- **Phạm vi mã:** `services/runtime`, `images/crucible-mirror`, `.github/workflows/ci.yml`.

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Giao việc | Giao công cụ viết toàn bộ mã M1 còn lại, thành viên đọc và học theo sau; chọn làm #13 trước | TV-QĐ |
| Điểm làm rõ | Chọn đưa image `crucible-mirror` vào #13 (chạy trên `cr-lab` ở #15); chọn chạy kiểm thử `runsc` trong CI cộng thủ công trên `cr-lab` | TV-QĐ |
| Duyệt đặc tả | Duyệt `spec.md`, `plan.md`, `tasks.md` trước khi viết mã | TV-QĐ |
| Kiểm chứng trên máy phiên | Yêu cầu bật máy ảo `cr-lab` để kiểm chứng ngay thay vì chờ #15; chọn bộ chuyển tiếp chạy gVisor cho mỗi phiên `mirror` khi máy chủ gói không nối động được vào mạng phiên; giao công cụ tự quyết các vấn đề kỹ thuật còn lại | TV-QĐ |
| Đặc tả | Soạn spec, plan, tasks; phát hiện BR-M1.29 dùng lý do `PROVISION_TIMEOUT` không có trong hợp đồng và `invalidCommand` chưa được hiện thực | AI-TH |
| Mã | Kết nối SSH qua `docker system dial-stdio`; `SESSION_RUNTIME`, chi phí sandbox; ghi tệp qua exec `tar`; lớp bọc `setup` và lớp bọc dọn nhóm tiến trình; `invalidCommand`; terminal qua `script -qc`; mạng `internal` của phiên `mirror`; image `crucible-mirror` | AI-TH |
| Kiểm thử | Ca theo FR-001, BR-M1.15, BR-M1.29, BR-M1.30, FR-008, FR-009, I4, I5; kiểm thử SSH bằng lệnh `ssh` giả; khóa tệp giữa gói kiểm thử trình điều khiển và e2e; bước CI cài gVisor | AI-TH |
| Kiểm chứng trên `cr-lab` | Chạy kiểm thử trình điều khiển qua SSH thật với `runsc`, kiểm thử xuất bản 4 bài mẫu × 5 seed, I5, I6, I11, I13 với máy chủ gói thật; tìm và sửa: DNS nhúng không chạy dưới gVisor, mạng không nối được vào sandbox đang chạy, `nc` chuyển tiếp chậm (viết `crucible-relay`, image bộ công cụ 1.1.0), `timeout` của BusyBox để lại tiến trình mang nguyên script (viết lớp bọc exec tự canh thời hạn) | AI-TH |

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 51 | Giao viết mã M1, bắt đầu #13; trả lời hai điểm làm rõ; duyệt đặc tả | Soạn spec, plan, tasks; hiện thực T001–T020 trên nhánh `feat/m1-gvisor`, mỗi việc một commit, kiểm thử viết trước. Tìm ra nguyên nhân ca D10 chập chờn: `runtime-api` trong e2e đối soát và xóa container của kiểm thử trình điều khiển chạy song song | Bật `cr-lab` để kiểm chứng ngay; chọn bộ chuyển tiếp gVisor cho phiên `mirror`; giao tự quyết phần kỹ thuật còn lại. Kiểm chứng trên `cr-lab` đạt toàn bộ sau năm lần sửa; chờ CI và review pull request |

Ước lượng đóng góp: thành viên khoảng 10% (giao việc, quyết định phạm vi, duyệt đặc tả, yêu cầu kiểm chứng trên máy
phiên, chọn hướng cho máy chủ gói), công cụ khoảng 90% (đặc tả, mã, kiểm thử, kiểm chứng, tài liệu).

### 7.5. M1: hàng đợi, hạn mức giờ máy và đặt trước tài nguyên (Issue #19, #21)

- **Yêu cầu:** `specs/006-runtime-hang-doi-han-muc/`; CR-MOD-M1 mục 5.1, 5.2, 7, 8, 10; BR-M1.2–BR-M1.8,
  BR-M1.18–BR-M1.21, BR-M1.28, BR-M1.32; AC-R2.1–AC-R2.8, AC-L2.1, AC-L2.13.
- **Phạm vi mã:** `services/runtime`.

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Thứ tự việc | Chọn làm #19 cùng #21 sau #13; nhờ thêm người review PR #60 | TV-QĐ |
| Điểm làm rõ | Tài khoản hạn mức chưa có được tự tạo với giá trị mặc định; chỗ đặt trước tính chi phí bộ chuyển tiếp `mirror`; cấp phiên xét đặt trước sắp giữ chỗ trong thời gian dự kiến của phiên | TV-QĐ |
| Duyệt đặc tả | Duyệt `spec.md`, `plan.md`, `tasks.md` cùng sáu quyết định kỹ thuật của công cụ trước khi viết mã | TV-QĐ |
| Đặc tả | Soạn spec, plan, tasks; phát hiện các điểm tài liệu chưa trả lời (tài khoản chưa tồn tại, chi phí bộ chuyển tiếp, phiên luyện tập chồng khung giữ chỗ) và khóa dòng không chặn được đặt trước mới | AI-TH |
| Mã | Gói `capacity` (chi phí, dòng thời gian, quyết định cấp phiên, tìm khung giờ); vòng xếp hàng; hạn mức và sổ giờ máy; tài khoản hạn mức phân cấp; đặt trước và sức chứa; nhận sự kiện với thử lại và DLQ; trình điều khiển giả | AI-TH |
| Kiểm thử | Đơn vị cho `capacity`; tích hợp với CSDL thật và trình điều khiển giả cho hàng đợi, hạn mức, đặt trước qua HTTP; tích hợp với RabbitMQ cho bộ nhận sự kiện; kiểm thử tải SC-002, SC-004 | AI-TH |

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 52 | Hỏi các đầu việc còn lại và tiến độ của M1; chọn làm #19, #21; trả lời ba điểm làm rõ; duyệt đặc tả | Soạn spec, plan, tasks; hiện thực T001–T025 trên nhánh `feat/m1-hang-doi-han-muc`, mỗi nhóm việc một commit, kiểm thử viết trước. Phát hiện hàng đợi quorum của RabbitMQ 4 không tăng `x-delivery-count` khi trả tin để giao lại, chuyển sang tự đếm số lần thử lại | Chờ CI và review pull request |

Ước lượng đóng góp: thành viên khoảng 10% (chọn thứ tự việc, trả lời điểm làm rõ, duyệt đặc tả), công cụ khoảng 90%
(đặc tả, mã, kiểm thử, tài liệu).
### 7.6. M1: sửa lỗi an ninh sau review toàn bộ module

- **Yêu cầu:** CR-DOC-05 T6, T7, I7; BR-M1.21; ADR-0011; danh sách lỗi của lượt review toàn bộ M1 ngày 16/12/2026.
- **Phạm vi mã:** `services/runtime`, `images/crucible-tools`.

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Yêu cầu review | Yêu cầu một agent khác review lại sau khi sửa lỗi chặn của PR #64, rồi review toàn bộ logic M1 | TV-QĐ |
| Review | Bốn agent độc lập theo mảng (hàng đợi và hạn mức, vòng đời và sự kiện, API và phân quyền, trình điều khiển và cách ly), mỗi phát hiện kèm kiểm thử thăm dò; tổng hợp thành P0, P1, P2 | AI-TH |
| Thứ tự sửa | Chọn sửa P0 ngay, P1 trước các chức năng của mốc MC; chọn gắn bộ công cụ ngay dưới `/` và đổi hợp đồng | TV-QĐ |
| Sửa P1 vòng đời, sự kiện | Tick xét lại điều kiện trên dòng đã khóa; phiên không kẹt `PROVISIONING`; lấy mẫu bộ nhớ ngoài vòng `Run`; relay giữ sự kiện bị broker trả về và gửi theo thứ tự ghi (migration 0003); nhận sự kiện container dừng trước khi đối soát; sổ giờ máy không tính thừa phút; mỗi lỗi có kiểm thử hồi quy hỏng với mã cũ | AI-TH |
| Sửa P0 | Gắn bộ công cụ tại `/.crucible-bin`; phát hiện thêm liên kết mềm tuyệt đối của BusyBox cũng bị chiếm được, đổi sang liên kết cứng (bộ công cụ 1.2.0); script của exec đi qua stdin; giới hạn chuẩn hóa số JSON; chặn ghi tài khoản gốc; kiểm chứng trên gVisor của `cr-lab` | AI-TH |

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 53 | Yêu cầu review toàn bộ M1 và chọn thứ tự sửa, cách sửa lỗi làm giả kết quả chấm | Bốn lượt review độc lập; xác nhận lại các lỗi P0; sửa bốn lỗi P0 kèm kiểm thử hồi quy; pull request hợp đồng riêng cho đường dẫn bộ công cụ; cập nhật CR-DOC-05 1.4, ADR-0011, CR-MOD-M1 1.8 | Chờ review |

Ước lượng đóng góp: thành viên khoảng 10% (yêu cầu review, quyết định thứ tự và cách sửa), công cụ khoảng 90% (review,
kiểm thử thăm dò, mã, tài liệu).

### 7.7. Triển khai lên môi trường chuẩn (Issue #15, #16) và thử nghiệm S5

- **Yêu cầu:** `specs/008-trien-khai/`; CR-DOC-04 mục 3, 5; CR-DOC-06 mục 3 (S5), mục 6; ADR-0008, ADR-0009.
- **Phạm vi mã:** `deploy/`, `infra/`, `.github/workflows/`, `web/Dockerfile`, `services/runtime/Dockerfile`, `images/`.

| Hạng mục | Nội dung | Loại |
|---|---|---|
| Giao việc | Yêu cầu thực hiện S5; chọn làm #15, #16 trước các chức năng còn lại của M1 | TV-QĐ |
| Điểm làm rõ | Chọn đổi image sang `ghcr.io/nhatminh0311`; giữ kiến trúc hai máy ảo, `cr-lab` mặc định 16 GB và nâng khi demo; Tailscale tùy chọn; `SANDBOX_OVERHEAD_MEMORY` 80 MiB từ ba phương án kèm số đo | TV-QĐ |
| Duyệt đặc tả | Duyệt `spec.md`, `plan.md`, `tasks.md` trước khi viết mã | TV-QĐ |
| Thử nghiệm S5 | Thiết kế phép đo (so sánh `runc`/`runsc`, tìm ngưỡng, tải kết hợp), 176 lần đo và 66 lần đo bổ sung trên `cr-lab`; phát hiện 64 MiB không đủ cho phiên `medium` nhiều tiến trình; phát hiện máy chủ gói không chạy lại sau khi `cr-lab` khởi động lại do tệp filestore của gVisor | AI-TH |
| Rủi ro tên image | Phát hiện tổ chức `crucible-project` không tồn tại trên GitHub: CI không đẩy được và tên có thể bị chiếm | AI-TH |
| Mã | Workflow `images.yml` (Trivy, action ghim theo commit), image `web`, image `runtime-api` có SSH, `deploy/` (Compose, Caddy, realm, `deploy.sh`, `smoke.sh`), `push-deploy.sh`, cloud-init (Tailscale, dịch vụ systemd của máy chủ gói và dọn filestore), job CI kiểm tra cấu hình | AI-TH |
| Kiểm chứng | Triển khai thật lên hai máy ảo: chín dịch vụ healthy, kiểm tra sau triển khai tạo phiên `runsc` trên `cr-lab`; đăng nhập `sv1` và gõ terminal qua `wss://crucible.local` bằng Chrome không giao diện; triển khai lại cùng tag, quay lui, lỗi kéo image; khởi động lại và tắt đột ngột `cr-lab`; tìm và sửa: lỗi 503 thoáng qua sau khi Caddy nạp lại, ghi tag vào `.env` trước khi kéo image, secret có ký tự làm hỏng JSON | AI-TH |

| Vòng | Thành viên đặt ra | Công cụ thực hiện | Kết quả đánh giá của thành viên |
|---|---|---|---|
| 54 | Yêu cầu thực hiện S5, chọn làm #15, #16; trả lời bốn điểm làm rõ; duyệt đặc tả | Đo chi phí gVisor trên `cr-lab`; soạn spec 008; pull request #65 đổi tên image trong `contracts/`; hiện thực T002–T014 mỗi việc một commit; triển khai thật, đo bộ nhớ `cr-server`, viết `docs/spikes/S5.md`; cập nhật CR-DOC-04 1.5, CR-MOD-M1 1.7 | Chờ review |

Ước lượng đóng góp: thành viên khoảng 10% (chọn việc, quyết định tên image, kích thước máy ảo, giá trị chi phí sandbox,
duyệt đặc tả), công cụ khoảng 90% (thiết kế và thực hiện phép đo, đặc tả, mã, triển khai thử, tài liệu).

## Lịch sử thay đổi

| Phiên bản | Ngày | Nội dung |
|---|---|---|
| 1.0 | 17/10/2026 | Ghi nhận giai đoạn 1 |
| 1.1 | 17/10/2026 | Vòng 15, 16: sức chứa, hạn mức theo giảng viên, giám sát tài nguyên |
| 1.2 | 18/10/2026 | Vòng 17: dạng bài, bài mạng nhiều máy; vòng 18: mẫu kịch bản, chẩn đoán |
| 1.3 | 18/10/2026 | Vòng 19: hướng phát triển, capability `NET_ADMIN` |
| 1.4 | 18/10/2026 | Vòng 20: bài định tuyến, thử nghiệm S7 |
| 1.5 | 18/10/2026 | Giai đoạn 2, vòng 21: thử nghiệm S1 |
| 1.6 | 18/10/2026 | Vòng 22: môi trường bị dừng, cộng giờ thi |
| 1.7 | 18/10/2026 | Vòng 23: tham số hệ thống |
| 1.8 | 18/10/2026 | Vòng 24: lịch sử commit, vai trò quản trị |
| 1.9 | 18/10/2026 | Vòng 25: sĩ số lớp và đặt trước |
| 1.10 | 18/10/2026 | Vòng 26: chế độ docker, hai ngôn ngữ |
| 1.11 | 18/10/2026 | Vòng 27: chế độ docker của runtime-api |
| 1.12 | 26/10/2026 | Giai đoạn 3, vòng 32–34: rút gọn kiến trúc M1, kho mã mới |
| 1.13 | 26/10/2026 | Vòng 35: Spec Kit do thành viên tự khởi tạo; vòng 36: lộ trình theo ngày duyệt |
| 1.14 | 27/10/2026 | Vòng 37: thử nghiệm S1 |
| 1.15 | 27/10/2026 | Vòng 38: quy tắc bộ mô tả tệp và mã thoát của lệnh trong môi trường phiên |
| 1.16 | 28/10/2026 | Vòng 39: cách đếm tác vụ của `PidsLimit`, tiến trình khởi tạo của container phiên |
| 1.17 | 04/11/2026 | Giai đoạn 4, vòng 40: Thiết kế chi tiết module M3 (Issue #39) |
| 1.18 | 12/11/2026 | Vòng 41, 42: Hiệu đính thiết kế module M3 theo nhận xét PR, đổi tên Giai đoạn 4 |
| 1.19 | 12/11/2026 | Vòng 43: duyệt thiết kế M3, đổi khung giờ của đặt trước |
| 1.20 | 26/11/2026 | Giai đoạn 5, vòng 44–46: Hiện thực và hiệu đính Quản lý lớp học, hạn mức lớp, nhập CSV theo nhận xét PR vòng 1 và vòng 2 (Issue #40) |
| 1.21 | 09/12/2026 | Vòng 47: thử nghiệm S4 |
| 1.22 | 10/12/2026 | Giai đoạn 5, vòng 48–50: Hoàn tất PR #56 (Issue #40) và hiện thực, hiệu đính Lộ trình luyện tập theo nhận xét PR #57 (Issue #41) |
| 1.23 | 11/12/2026 | Giai đoạn 5, vòng 51: M1 phiên chạy bằng gVisor (Issue #13) |
| 1.24 | 12/12/2026 | Giai đoạn 5, vòng 52: M1 hàng đợi, hạn mức giờ máy và đặt trước tài nguyên (Issue #19, #21) |
| 1.25 | 16/12/2026 | Giai đoạn 5, vòng 53: M1 sửa lỗi an ninh sau review toàn bộ module |
| 1.26 | 16/12/2026 | Giai đoạn 5, vòng 54: triển khai lên môi trường chuẩn (Issue #15, #16) và thử nghiệm S5 |
| 1.27 | 16/12/2026 | Giai đoạn 5, vòng 55–56: Hiện thực và hiệu đính Bài tập có thời hạn, chính sách nộp muộn, gia hạn riêng và cảnh báo tải cao điểm theo nhận xét PR #61 (Issue #42) |
| 1.28 | 17/12/2026 | Giai đoạn 5, vòng 57: Hiện thực Thông báo trong ứng dụng (`SCR-02`), hàng đợi email outbox và mẫu song ngữ `vi`/`en` theo `locale` (Issue #43, #44) |
| 1.29 | 23/12/2026 | Giai đoạn 5, vòng 58: Hiện thực Kỳ thi — lên lịch có đặt trước, phòng chờ, vào thi, nộp tự động, bù giờ, cộng giờ (Issue #45) |
| 1.30 | 24/12/2026 | Giai đoạn 5, vòng 59: Hiện thực Tham số hệ thống M3 `/v1/settings` và lịch sử thay đổi (Issue #46) |
| 1.31 | 27/12/2026 | Giai đoạn 5, vòng 60: Hiện thực Giám sát kỳ thi (`SCR-27`), xem trực tiếp terminal và xem lại bản ghi (`SCR-28`) (Issue #47) |
| 1.32 | 29/12/2026 | Giai đoạn 5, vòng 61: Hiện thực Tín hiệu gian lận, biên bản, công bố điểm, phúc khảo và bảng điểm CSV (Issue #48) |
