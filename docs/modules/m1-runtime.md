# Thiết kế module M1 — Phiên thực hành và tài nguyên

| Thuộc tính | Giá trị |
|---|---|
| Mã tài liệu | CR-MOD-M1 |
| Phiên bản | 1.20 |
| Ngày ban hành | 17/12/2026 |
| Người phụ trách | Trưởng nhóm (`NhatMinh0311`) |
| Tài liệu liên quan | CR-DOC-01 mục 5.1, 7.1; CR-DOC-02; CR-DOC-03; CR-DOC-04; CR-DOC-05; ADR-0002, ADR-0003, ADR-0006, ADR-0007, ADR-0011, ADR-0016 |

Các mục còn phụ thuộc kết quả thử nghiệm được đánh dấu (S1)–(S5) (CR-DOC-06 mục 3).

## 1. Phạm vi và trách nhiệm

MVP gồm R01–R13. R14 (môi trường nhiều máy) và R15 (bài lab Docker) để sau.

M1 chạy môi trường của phiên bằng container Docker trên một máy phiên (`cr-lab`) với runtime gVisor (`runsc`). Thành
phần điều khiển (`runtime-api`) chạy trên máy nền tảng (`cr-server`) và gọi Docker Engine của máy phiên qua SSH
(ADR-0002, ADR-0009).

## 2. Thành phần triển khai

Một Go module `services/runtime` với một chương trình `runtime-api`, chạy một bản:

| Phần | Thư viện chính | Trách nhiệm |
|---|---|---|
| API | `net/http`, oapi-codegen (sinh từ `contracts/runtime-api.yaml`), pgx, golang-migrate | API tại `contracts/runtime-api.yaml`; kiểm tra hạn mức; ghi phiên; cấp vé; chạy lệnh kiểm tra |
| Vòng phiên | — | Xếp hàng và cấp chỗ; hết hạn, không hoạt động; lấy mẫu tài nguyên; đối soát với máy phiên; dọn tài nguyên mồ côi |
| Trình điều khiển `docker` | Docker Engine API (`github.com/moby/moby/client`) | Dựng, exec, terminal, xóa container và mạng của phiên; kéo sẵn image; đọc số đo |

Luồng exec của Docker Engine khác nhau theo chế độ: với `Tty: false` (lệnh kiểm tra, script khôi phục) hai luồng
`stdout` và `stderr` được ghép kênh trên một kết nối, mỗi khung có tiêu đề 8 byte, nên phải tách bằng `stdcopy.StdCopy`;
với `Tty: true` (terminal) luồng là byte thô. Nhật ký của tiến trình chính lấy qua `ContainerLogs`, đi đường khác với đầu
ra của exec.
| Terminal | `coder/websocket` | Terminal WebSocket, người xem trực tiếp, ghi asciicast, tái dựng dòng lệnh |
| Sự kiện | `amqp091-go` | Chuyển tiếp outbox; nhận sự kiện của M2, M3 |
| Lưu bản ghi | `minio-go` (S3) | Tải bản ghi phiên lên SeaweedFS (spec 009) |

Tầng phiên làm việc với môi trường qua giao diện `driver.Driver`, không biết môi trường chạy ở đâu. Trên máy phát triển,
cùng chương trình gọi Docker Engine cục bộ với runtime `runc` (CR-DOC-03 mục 2.3).

## 3. Môi trường của phiên

### 3.1. Container phiên

| Thuộc tính | Giá trị |
|---|---|
| Tên | `crucible-session-<sessionId>` |
| Nhãn | `crucible.dev/session=<sessionId>`, `crucible.dev/managed-by=runtime-api` |
| Runtime | `runsc` trên môi trường chuẩn (`SESSION_RUNTIME`), `runc` trên máy phát triển |
| Lệnh | Theo image (`tini -- sleep infinity`); PID 1 là tiến trình khởi tạo do M1 chèn (`Init`, BR-M1.31); terminal và lệnh kiểm tra đều đi qua exec |
| Giới hạn | `Memory` bằng `MemorySwap` = bộ nhớ của mức tài nguyên + `SANDBOX_OVERHEAD_MEMORY` (giới hạn áp dụng cho cả sandbox gVisor, CR-DOC-04 mục 10); `NanoCPUs` theo mức tài nguyên; `PidsLimit` 512; lớp ghi của hệ thống tệp gốc tối đa 1 GiB do cấu hình runtime `runsc` của máy phiên (CR-DOC-04 mục 3.4) |
| Bảo mật | Bộ capability mặc định của Docker, `CapAdd` theo BR-M1.26; `no-new-privileges`; không gắn socket Docker, không gắn thư mục của máy |
| Bộ công cụ kiểm tra | Volume `crucible-tools-<phiên bản>` tạo từ image `crucible-tools`, gắn chỉ đọc tại `/.crucible-bin` (ADR-0011, CR-DOC-05 T6). Volume chỉ được dùng khi có tệp đánh dấu chép xong; thiếu thì xóa nội dung và chép lại dưới khóa `flock` |
| Mạng | `none`, hoặc mạng riêng của phiên với `network: mirror` (mục 3.2) |
| Khởi động lại | Không (`RestartPolicy: no`): vượt giới hạn bộ nhớ hoặc số tiến trình làm dừng cả sandbox; nếu khởi động lại, container thành môi trường mới trống trong khi phiên vẫn tiếp tục (BR-M1.17) |
| Tên máy | `lab` |

### 3.2. Mạng của phiên

| `network` | Cách dựng |
|---|---|
| `none` | `NetworkMode: none`; container chỉ có giao diện loopback |
| `mirror` | Mạng Docker `internal` riêng của phiên `crucible-net-<sessionId>` mang nhãn của phiên (không có đường ra ngoài), chỉ gồm container phiên và bộ chuyển tiếp `crucible-mirror-fwd-<sessionId>`. Bộ chuyển tiếp chạy `crucible-relay` của bộ công cụ bằng cùng runtime với phiên, không quyền root, không capability, hệ thống tệp chỉ đọc, bộ nhớ 32 MiB cộng chi phí sandbox; nó được nối thêm mạng `MIRROR_NETWORK` của máy chủ gói **trước khi khởi động** và chỉ chuyển cổng 3142 tới máy chủ gói. Tên `mirror` được ghi vào `/etc/hosts` của phiên (trỏ tới bộ chuyển tiếp); môi trường nhận thêm tệp `/etc/apt/apt.conf.d/01crucible-mirror` đặt `Acquire::http::Proxy "http://mirror:3142"`, nên `apt-get` trong `setup` và terminal dùng máy chủ gói mà bài lab không cần khai báo. Bộ chuyển tiếp và mạng bị xóa khi hủy phiên hoặc dựng thất bại; thiếu máy chủ gói hoặc mạng của nó làm phiên `FAILED` với lý do `PROVISION_FAILED` |

Ba hạn chế của gVisor quyết định cách dựng này (kiểm chứng trên `cr-lab`, #13): mạng nối vào sandbox đang chạy không
xuất hiện bên trong, nên máy chủ gói không thể nối động vào mạng của từng phiên; DNS nhúng của Docker (`127.0.0.11`) không
hoạt động, nên tên `mirror` đi qua `/etc/hosts`; `nc` của BusyBox chuyển dữ liệu chậm khi máy chủ gói gửi từng phần lúc
đang tải từ kho gốc, nên bộ chuyển tiếp dùng `crucible-relay`.

Máy chủ gói (image `images/crucible-mirror`, apt-cacher-ng) chạy thường trực trong gVisor, nối mạng `bridge` để tải từ kho
gốc và mạng `internal` `MIRROR_NETWORK` cho các bộ chuyển tiếp; cả hai mạng được nối trước khi khởi động, `/etc/resolv.conf`
gắn chỉ đọc từ resolver của máy phiên. Nó chỉ phục vụ kho Ubuntu, Debian khai báo trong cấu hình, chỉ kết nối IPv4, từ chối
địa chỉ khác và `CONNECT`; container của nó không mang nhãn `crucible.dev/managed-by` nên không bị đối soát xóa. Bộ chuyển
tiếp mang nhãn `crucible.dev/role=mirror-forwarder`: không được liệt kê là môi trường của phiên và việc nó dừng không làm
phiên kết thúc.
Mỗi phiên một mạng riêng nên hai phiên không thấy nhau. Dải địa chỉ của các mạng phiên lấy từ `default-address-pools`
của Docker trên máy phiên, mỗi mạng một khối `/28` (CR-DOC-04 mục 3.3).

### 3.3. Nguồn sự thật và đối soát

Bảng `sessions` trong CSDL `runtime` là nguồn sự thật về trạng thái mong muốn và pha của phiên. Docker trên máy phiên là
trạng thái thực tế. `runtime-api` đối soát hai bên khi khởi động và mỗi 60 giây:

| Tình huống | Xử lý |
|---|---|
| Container, mạng mang nhãn của Crucible nhưng không thuộc phiên chưa kết thúc | Xóa (BR-M1.12) |
| Phiên ở `READY`, `EXPIRING` mà container không còn | Phiên chuyển `TERMINATED` (BR-M1.12) |
| Phiên ở `PROVISIONING` khi `runtime-api` khởi động lại | Phiên chuyển `FAILED` với lý do `PROVISION_FAILED`; container dở dang bị xóa như tài nguyên mồ côi (mục 5.2) |
| Container của phiên đã dừng | Xử lý theo BR-M1.17, kể cả container dừng trong lúc `runtime-api` không chạy |
| Bộ chuyển tiếp, mạng riêng của phiên không còn container phiên | Xóa (BR-M1.12) |

## 4. Quy tắc nghiệp vụ

| Mã | Quy tắc | Liên quan |
|---|---|---|
| BR-M1.1 | Mỗi học viên có tối đa một phiên `PRACTICE` và một phiên `EXAM` ở pha chưa kết thúc. Bảo đảm bằng chỉ mục duy nhất có điều kiện trên `sessions(owner_user_id, priority)` | AC-R1.3 |
| BR-M1.2 | Phiên `PRACTICE` bị từ chối khi tài khoản hạn mức đạt `maxConcurrentSessions` hoặc phần còn lại của trần tuần dưới 10 phút; phần còn lại = trần − số phút đã ghi sổ trong tuần − thời hạn cộng gia hạn của các phiên `PRACTICE` chưa kết thúc (kể cả `PENDING`) của tài khoản. Thời hạn của phiên mới được cắt về phần còn lại (spec 019). Phiên `EXAM` không bị kiểm tra giờ máy. Phiên `LAB_CI` tính vào tài khoản `system:lab-ci` | AC-R2.4, AC-R2.9 |
| BR-M1.3 | Giờ máy của một phiên = số phút làm tròn lên từ `readyAt` tới `endedAt` (hoặc `lostAt`), bằng 0 nếu phiên chưa từng sẵn sàng; không vượt thời hạn cộng gia hạn đã cấp; ghi một lần vào sổ khi phiên kết thúc. Tuần bắt đầu lúc 00:00 thứ Hai giờ Việt Nam | AC-R2.5, AC-R2.9 |
| BR-M1.4 | Phiên chờ được cấp theo thứ tự ưu tiên `EXAM` > `PRACTICE` > `LAB_CI`, cùng ưu tiên thì theo thời điểm tạo | AC-R2.1 |
| BR-M1.5 | Không dừng phiên đang chạy để lấy chỗ | AC-R2.1 |
| BR-M1.6 | Chỗ đặt trước được giữ từ `startsAt` − `reservation.leadMinutes` (giá trị chốt khi tạo đặt trước, cột `lead_minutes`) tới `endsAt` (hoặc tới lúc kỳ thi đóng); trong khoảng này, phần chỗ đặt trước chưa dùng chỉ cấp cho phiên `EXAM` có cùng `reservationRef` và cùng mức tài nguyên. Phiên khác chỉ được cấp khi còn đủ chỗ trong suốt khoảng từ lúc cấp tới lúc cấp + `ttlMinutes`, sau khi trừ các đặt trước có khung giữ chỗ chồng lấn khoảng đó; gia hạn không xét lại | AC-R2.2 |
| BR-M1.7 | Đặt trước mới bị từ chối nếu làm tổng chỗ đặt trước của các đặt trước chồng lấn thời gian vượt `reservation.maxCapacityRatio` × sức chứa của mức tài nguyên; phần còn lại dành cho luyện tập. Đặt trước đã tạo được giữ khi tham số giảm | AC-L2.1 |
| BR-M1.8 | Phiên ở `PENDING` quá `queue.timeoutMinutes` chuyển `FAILED` với lý do `QUEUE_TIMEOUT` | AC-R2.3 |
| BR-M1.9 | Phiên `PRACTICE` không có dữ liệu nhập trong `idleMinutes` bị kết thúc với lý do `IDLE`; cảnh báo gửi qua terminal trước 2 phút, học viên nhập lại thì gỡ cảnh báo bằng khung `warning-cleared` (CR-DOC-03 mục 6). Không áp dụng cho `EXAM` | AC-R1.4 |
| BR-M1.10 | Chỉ phiên `PRACTICE` ở pha `READY`, `EXPIRING` được gia hạn; tổng gia hạn không vượt `maxExtensionMinutes` (409, xét trước hạn mức); số phút gia hạn được cắt về phần còn lại của trần tuần (BR-M1.2), còn dưới 5 phút thì 402 `QUOTA_EXHAUSTED` | AC-R1.5, AC-R2.9 |
| BR-M1.11 | Docker Engine của máy phiên không phản hồi liên tục quá `LAB_LOST_AFTER`: phiên `READY`, `EXPIRING` chuyển `LOST` (giờ máy tính tới lúc mất kết nối, phát `runtime.session.lost`); phiên `PROVISIONING` chuyển `FAILED` (`PROVISION_FAILED`); phiên `PENDING` và phiên tạo mới chờ trong hàng đợi, không phiên nào được cấp cho tới khi kết nối lại. Khi kết nối lại, môi trường của các phiên `LOST` bị xóa, phiên chuyển `TERMINATED` với lý do `NODE_LOST` (spec 014) | AC-R4.1 |
| BR-M1.12 | Container, mạng mang nhãn `crucible.dev/managed-by=runtime-api` không thuộc phiên chưa kết thúc bị xóa trong vòng 2 phút (đối soát mỗi 60 giây; tài nguyên của phiên `PROVISIONING`, `LOST` được giữ, không đối soát khi đang mất kết nối); phiên `READY`, `EXPIRING` mà container không còn trên máy phiên được chuyển `TERMINATED` với lý do `ADMIN` và phát sự kiện | AC-R4.2 |
| BR-M1.13 | Vé terminal chỉ cấp cho chủ phiên ở pha `READY`, `EXPIRING`; hết hạn sau 30 giây; dùng một lần; chỉ lưu mã băm SHA-256 | AC-R3.1 |
| BR-M1.14 | Mỗi phiên có tối đa một kết nối tương tác; kết nối mới đóng kết nối cũ với mã 4009 | CR-DOC-03 mục 6 |
| BR-M1.15 | Khi `SESSION_RUNTIME=runsc`, `runtime-api` chỉ tạo container phiên với runtime `runsc` và không khởi động nếu Docker của máy phiên không có runtime này | ADR-0003 |
| BR-M1.16 | Mỗi phiên chạy tối đa một lệnh exec (`CHECK` hoặc `RESTORE`) tại một thời điểm (`EXEC_BUSY`); chỉ ở pha `READY`, `EXPIRING`. `RESTORE` chạy bằng shell và `PATH` của môi trường, `CHECK` chạy bằng bộ công cụ chỉ đọc | CR-DOC-03 mục 7 |
| BR-M1.17 | Container phiên dừng khi phiên chưa được yêu cầu kết thúc làm phiên chuyển `TERMINATED`: lý do `OUT_OF_MEMORY` khi Docker báo `OOMKilled`, `ENVIRONMENT_FAILED` với mọi trường hợp khác (vượt giới hạn số tiến trình, tiến trình chính kết thúc, lỗi sandbox). Container không được khởi động lại | AC-C1.8, AC-L2.11 |
| BR-M1.18 | Tổng `weekly_minutes` của các tài khoản con không vượt `weekly_minutes` của tài khoản cha; phần chưa chia dùng cho phiên tính trực tiếp vào tài khoản cha. Kiểm tra trong transaction có khóa dòng tài khoản cha | AC-R2.6 |
| BR-M1.19 | Phiên `PRACTICE` bị từ chối khi tổng phiên chưa kết thúc (kể cả `PENDING`) của tài khoản cha và mọi tài khoản con đạt `max_concurrent_sessions` của tài khoản cha | AC-R2.6 |
| BR-M1.20 | Chỗ × giờ của đặt trước = `slots` × thời lượng tính theo giờ, làm tròn lên theo nửa giờ; tính vào tháng dương lịch (giờ Việt Nam) chứa `startsAt` của tài khoản gốc. Tổng trong tháng không vượt `monthly_reservation_slot_hours`. Hủy trước `startsAt` hoàn lại; kết thúc sớm do kỳ thi đóng không hoàn lại | AC-R2.7 |
| BR-M1.21 | Scope `runtime.quota.write` chỉ ghi tài khoản có `parent_ref` và không đang có tài khoản con; tài khoản không có cha chỉ vai trò `ADMIN` ghi, trừ tài khoản lớp `class:` do `runtime-api` tự tạo khi phiên hoặc đặt trước dùng tài khoản chưa có và chưa có đặt trước còn mở (M3 nhận nó làm tài khoản con của lớp). Tài khoản cha phải là tài khoản gốc (hai cấp). Tài khoản cha chưa tồn tại, và tài khoản của phiên hoặc đặt trước chưa tồn tại, được tạo thành tài khoản gốc với giá trị `quota.default*` hiện hành | AC-R2.8 |
| BR-M1.22 | Phiên `PRACTICE`, `EXAM` có CPU dùng trung bình trong `cpuAbuse.windowMinutes` từ `cpuAbuse.ratio` lần giới hạn CPU trở lên bị coi là dùng CPU bất thường. Không áp dụng cho phiên `LAB_CI` và phiên có `environment.cpuIntensive` | AC-R5.1, AC-R5.4 |
| BR-M1.23 | Phiên `PRACTICE` dùng CPU bất thường nhận khung `warning` mã `CPU_ABUSE` với `terminateAt` = thời điểm phát hiện + `cpuAbuse.graceMinutes` và sự kiện `resource-alert` (`WARNED`). Tới `terminateAt`, nếu CPU trung bình trong `cpuAbuse.graceMinutes` vừa qua vẫn từ ngưỡng trở lên, phiên chuyển `TERMINATED` với lý do `RESOURCE_ABUSE`; nếu không, cảnh báo được gỡ bằng khung `warning-cleared`, lần phát hiện ghi `WARNED` và phiên chỉ được xét lại khi có đủ dữ liệu một cửa sổ `cpuAbuse.windowMinutes` tính từ lúc gỡ (spec 013) | AC-R5.1 |
| BR-M1.24 | Phiên `EXAM` dùng CPU bất thường không bị kết thúc; phát `runtime.session.resource-alert` (`REPORTED`), tối đa một lần mỗi 10 phút cho một phiên | AC-R5.2, AC-L2.10 |
| BR-M1.25 | Mỗi lần phát hiện được ghi vào `resource_violations` với cách xử lý cuối cùng; không có biện pháp tự động theo số lần vi phạm | AC-R5.3 |
| BR-M1.26 | `environment.capabilities` chỉ chứa giá trị có trong `SESSION_ALLOWED_CAPABILITIES`, nếu không từ chối tạo phiên với 422 `ENVIRONMENT_NOT_ALLOWED`. Capability được thêm vào `CapAdd` của container phiên; phiên không khai báo không có capability bổ sung (ADR-0016) | AC-C1.9 |
| BR-M1.27 | Tham số hệ thống của M1 (CR-DOC-01 mục 5.6) đọc từ bảng `settings` lúc khởi động rồi qua bộ nhớ đệm làm mới ở nền khi cũ hơn 30 giây (đọc tham số không chờ CSDL; CSDL lỗi thì giữ giá trị đã đọc gần nhất); bản dịch vụ nhận sửa ghi giá trị mới vào bộ nhớ đệm ngay; chỉ `ADMIN` sửa, giá trị ngoài khoảng hợp lệ hoặc không nguyên với đơn vị khác tỉ lệ trả 422 `SETTING_OUT_OF_RANGE`, khóa không có trả 404; mỗi lần sửa ghi `settings_history` trong cùng transaction, sửa trùng giá trị hiện hành không ghi; các lần sửa cùng một khóa được tuần tự hóa bằng khóa advisory, lần sau ghi đè (spec 012) | AC-P1.1–AC-P1.4 |
| BR-M1.28 | Đổi số chỗ của đặt trước chưa hủy và chưa qua `endsAt`: phần tăng được kiểm tra theo BR-M1.7 và BR-M1.20 như đặt trước mới, bị từ chối thì số chỗ giữ nguyên; giảm không xuống dưới số chỗ đang dùng; giảm trước `startsAt` hoàn lại chỗ × giờ của phần giảm | AC-L2.13 |
| BR-M1.29 | `environment.setup` (đã nối script lỗi cài sẵn) chạy một lần khi dựng môi trường, bằng `/bin/sh -e` của image, với `stdin` từ `/dev/null` và `stdout`, `stderr` vào `/var/log/crucible/setup.log` trong môi trường. Dịch vụ nền do script khởi động thừa hưởng ba bộ mô tả tệp này nên không giữ luồng của lệnh exec. Script thoát với mã khác 0 hoặc không thoát trong `SETUP_TIMEOUT` làm phiên chuyển `FAILED` với lý do `PROVISION_FAILED`; `failureDetail` gồm mã thoát (hoặc quá hạn) và tối đa 4 KiB cuối của tệp nhật ký | CR-DOC-03 mục 4.7 |
| BR-M1.30 | Lệnh exec trả mã thoát 126 hoặc 127 được trả về với `invalidCommand = true`. Sau khi lệnh exec với `purpose = CHECK` trả về hoặc hết thời hạn, M1 kết thúc cả nhóm tiến trình của lệnh trong môi trường; `setup` và lệnh với `purpose = RESTORE` tạo trạng thái nên tiến trình nền của chúng được giữ. Hủy `context` của bên gọi không tự dừng tiến trình trong container | CR-DOC-03 mục 7 |
| BR-M1.31 | Container phiên được tạo với tiến trình khởi tạo của Docker (`HostConfig.Init`) làm PID 1, để tiến trình mồ côi luôn được thu dọn mà không phụ thuộc `ENTRYPOINT` của image bài lab. Với `runc`, tiến trình đã kết thúc chưa được thu dọn chiếm một suất của `PidsLimit` cho tới khi hủy phiên; với `runsc`, suất được tính theo tác vụ của sandbox nên không bị chiếm, tiến trình khởi tạo vẫn cần để chuyển tiếp tín hiệu và giữ danh sách tiến trình của môi trường gọn (thử nghiệm S4) | CR-DOC-03 mục 4.7, mục 7 |
| BR-M1.32 | Đổi khung giờ của đặt trước chỉ được trước `startsAt` − `reservation.leadMinutes` (giá trị đã chốt khi tạo) của khung hiện tại, sau mốc này trả `RESERVATION_STARTED`. Khung giờ mới được kiểm tra theo BR-M1.7 không tính chính đặt trước đó; chỗ × giờ của khung cũ được hoàn lại và khung mới được tính theo BR-M1.20. Đổi số chỗ cùng lúc thì áp dụng cùng một thao tác, có khóa dòng đặt trước và tài khoản gốc; bị từ chối thì mọi trường giữ nguyên | CR-DOC-01 mục 5.6 |

## 5. Cấp phát

### 5.1. Mô hình sức chứa

- Chi phí một phiên = bộ nhớ của mức tài nguyên + chi phí gVisor (CR-DOC-04 mục 10). Bộ nhớ là tài nguyên giới hạn;
  CPU không được dùng để tính chỗ.
- Phiên `network: mirror` cộng thêm chi phí của bộ chuyển tiếp: 32 MiB + chi phí gVisor (mục 3.2).
- Bộ nhớ dành cho phiên = tổng bộ nhớ của máy phiên (`docker info`) − `LAB_RESERVED_MEMORY` (hệ điều hành, Docker, máy
  chủ gói nội bộ).
- Chi phí một chỗ đặt trước = chi phí phiên `mirror` của mức tài nguyên khi bản cài đặt có máy chủ gói, vì M1 không biết
  bài thi có dùng mạng `mirror`; như vậy phiên thi có chỗ đặt trước không phải chờ.
- Chi phí của phiên được chốt vào `sessions.capacity_bytes` lúc cấp, chi phí chỗ vào `reservations.slot_cost_bytes` lúc
  đặt trước; đổi cấu hình sau đó không làm lệch số đã dùng.
- Bộ nhớ đã dùng tại thời điểm t = tổng chi phí các phiên `PROVISIONING`, `READY`, `EXPIRING` dùng sức chứa chung + tổng
  `slots` × chi phí chỗ của các đặt trước đang giữ chỗ tại t (phiên dùng chỗ đặt trước nằm trong phần này cho tới hết
  khung giữ chỗ, sau đó tính vào sức chứa chung).
- Sức chứa của một mức tài nguyên = bộ nhớ dành cho phiên / chi phí chỗ của mức đó; bằng 0 khi máy phiên mất kết nối
  (BR-M1.11). Chưa đọc được `docker info` lần nào thì không cấp phiên.
- `GET /v1/capacity` trả `totalSlots` = sức chứa, `reservedSlots` = số chỗ đặt trước lớn nhất cùng lúc trong khung giữ
  chỗ của khung hỏi, `availableSlots` = `totalSlots` − `reservedSlots`, tức sức chứa trừ chỗ đặt trước chồng lấn khung giờ
  hỏi (M3 dùng để cảnh báo tải luyện tập). Số chỗ còn đặt trước được theo BR-M1.7 trả trong lỗi đặt trước dưới đây.
- Đặt trước bị từ chối trả `capacity.requiredSlots` và `capacity.availableSlots`, trong đó số chỗ còn là phần có thể đặt
  trước theo BR-M1.7 sau khi trừ các đặt trước chồng lấn.
- `GET /v1/capacity/windows` duyệt các mốc bắt đầu cách nhau 30 phút từ `from`, bỏ mốc làm khung giờ vượt ra ngoài
  `dailyStart`–`dailyEnd`, tính số chỗ còn như trên và trả `limit` khung giờ đầu tiên đủ `slots`; dừng sau 14 ngày.

Cấp phiên và ghi đặt trước chạy tuần tự qua một khóa advisory của PostgreSQL (`pg_advisory_xact_lock`) giữ tới hết
transaction, để hai thao tác đồng thời không cùng vượt giới hạn. Khóa dòng `SELECT ... FOR UPDATE` trên các đặt trước
chồng lấn không đủ vì không chặn được hai đặt trước mới chưa có dòng. Hạn mức khóa dòng tài khoản gốc.

### 5.2. Vòng xếp hàng

`runtime-api` chạy vòng xếp hàng mỗi khi có phiên mới, phiên kết thúc, và định kỳ mỗi 5 giây:

1. Lấy khóa sức chứa; chuyển phiên `PENDING` quá `queue.timeoutMinutes` sang `FAILED` (BR-M1.8).
2. Lấy các phiên còn ở `PENDING`, sắp theo BR-M1.4.
3. Với mỗi phiên: phiên `EXAM` có chỗ đặt trước theo BR-M1.6 được cấp vào chỗ đặt trước; phiên khác được cấp nếu đủ chỗ
   theo BR-M1.6 trong suốt thời gian dự kiến của phiên.
4. Phiên được cấp chuyển `PROVISIONING`, ghi `admittedAt`, chi phí và cờ dùng chỗ đặt trước; môi trường được dựng sau khi
   transaction kết thúc (mục 5.3).
5. Phiên không cấp được giữ `PENDING` và chặn mọi phiên cùng hoặc thấp ưu tiên hơn dùng sức chứa chung, để phiên nhỏ không
   chen trước phiên lớn đang chờ; phiên dùng chỗ đặt trước vẫn được xét.

Vị trí trong hàng đợi trả về ở `getSession` được tính từ danh sách `PENDING` theo cùng thứ tự. Khi `runtime-api` khởi động
lại, phiên `PENDING` được giữ trong hàng đợi; phiên `PROVISIONING` chuyển `FAILED`.

### 5.3. Dựng môi trường

```mermaid
sequenceDiagram
    autonumber
    participant A as runtime-api
    participant D as Docker Engine (cr-lab)
    participant C as Container phiên

    opt network = mirror
        A->>D: Tạo mạng internal crucible-net-<id>, nối crucible-mirror
    end
    A->>D: Tạo container (runsc, giới hạn, nhãn, bộ công cụ chỉ đọc)
    A->>D: Khởi động container
    A->>C: exec: /.crucible-bin/tar -x -o -C / (luồng tar các tệp của biến thể qua stdin)
    A->>C: exec: /bin/sh -e chạy setup, đầu ra vào /var/log/crucible/setup.log (thời hạn SETUP_TIMEOUT, BR-M1.29)
    alt Thành công
        A->>A: READY, readyAt, expiresAt, sự kiện vào outbox trong cùng transaction
    else Lỗi hoặc quá hạn
        A->>D: Xóa container và mạng
        A->>A: FAILED, PROVISION_FAILED
    end
```

Tệp của biến thể được ghi qua exec bằng `tar` của bộ công cụ, không dùng `CopyToContainer`, `CopyFromContainer` của
Docker: gVisor giữ lớp ghi của hệ thống tệp gốc bên trong sandbox, tệp sao chép từ máy vào không hiện ra bên trong và
tệp tạo bên trong không đọc được từ máy (S1). `tar` của BusyBox giải nén với `-o` (tương đương `--no-same-owner`) để tệp
thuộc người dùng chạy lệnh.

Mọi lệnh exec (`setup`, `CHECK`, `RESTORE`) chạy trong một lớp bọc bằng `sh` của bộ công cụ. Lớp bọc chạy script ở nền,
đọc trạng thái của nó trong `/proc` mỗi 50 ms và gửi `KILL` khi hết thời hạn; không dùng `timeout` của BusyBox vì tiến
trình canh giờ của nó tự tách nhóm và sống thêm tới hết thời hạn với dòng lệnh chứa nguyên script, làm `pgrep -f` của
bài lab khớp nhầm (kiểm chứng trên `cr-lab`). Với `CHECK` (BR-M1.30), lớp bọc làm trưởng nhóm tiến trình (tự `setsid` khi
chưa phải) và sau khi script kết thúc thì gửi `KILL` tới mọi tiến trình khác cùng nhóm, đọc mã nhóm trong
`/proc/<pid>/stat`. Việc dọn làm bên trong môi trường vì PID của exec do Docker trả là PID ở máy, không dùng được trong
sandbox gVisor.

Image của bài lab được kéo sẵn lên máy phiên khi bài lab được xuất bản và khi đặt trước được tạo (mục 8), nên thời gian
dựng thường chỉ gồm khởi động sandbox và chạy setup (S2).

### 5.4. Đồng bộ trạng thái với CSDL và sự kiện

Mỗi lần đổi pha, `runtime-api` cập nhật bảng `sessions` và ghi sự kiện vào `outbox` trong cùng một transaction, với
`sequence` tăng dần theo phiên; `sequence` bảo đảm bên nhận bỏ qua sự kiện trùng. Thao tác trên Docker làm trước, đổi
pha sau: nếu `runtime-api` dừng giữa hai bước, lần đối soát sau (mục 3.3) xử lý phần còn dở.

### 5.5. Đo tài nguyên của phiên

`runtime-api` lấy mẫu số đo của container phiên mỗi 15 giây qua Docker Engine API (thống kê một lần, không giữ luồng)
và giữ bộ nhớ cao nhất của phiên. Container dừng với `OOMKilled` được ghi thành `oomKilled` (BR-M1.17); trường hợp dừng
khác được ghi mã thoát vào lịch sử phiên. Khi phiên kết thúc, giá trị được ghi vào bảng `sessions`, trả trong
`resourceUsage` của `getSession` và sự kiện `runtime.session.terminated`. Độ chính xác của số đo dưới gVisor (phần chi
phí của sandbox có bị tính vào hay không) được xác định ở thử nghiệm S5.

Cùng lần lấy mẫu, `runtime-api` đọc tổng thời gian CPU của container và tính tỉ lệ CPU dùng so với giới hạn CPU của mức
tài nguyên cho từng khoảng 15 giây. Trung bình trượt `cpuAbuse.windowMinutes` và `cpuAbuse.graceMinutes` của tỉ lệ này là đầu vào của BR-M1.22,
BR-M1.23. Phiên mới sẵn sàng chưa đủ một cửa sổ dữ liệu thì chưa được xét. Số đo đọc cùng lời gọi `ContainerStats` với
bộ nhớ (tổng thời gian CPU của container; gVisor báo được qua `docker stats`, kiểm trên `cr-lab`). Chuỗi mẫu và cảnh báo
đang chờ nằm trong bộ nhớ của `runtime-api`: sau khi khởi động lại, phiên được xét lại khi đủ một cửa sổ mới và cảnh
báo đang chờ không tiếp tục (spec 013).

## 6. Terminal

| Mục | Thiết kế |
|---|---|
| Kết nối | `runtime-api` tiêu thụ vé (`UPDATE ... SET used_at = now() WHERE token_hash = $1 AND used_at IS NULL AND expires_at > now() RETURNING ...`), mở exec có TTY chạy `script -qc "bash -l" /dev/null` (image không có `script` thì `bash -l`, không có `bash` thì `sh -l`) tới container phiên qua Docker Engine API: PTY của exec dưới gVisor không có tên `/dev/pts/N`, `script` tạo PTY bên trong sandbox để `tty`, `gpg`, `screen` hoạt động (S1) |
| Một kết nối tương tác | Giữ trong bộ nhớ theo mã phiên (một bản `runtime-api`); kết nối mới đóng kết nối cũ với mã 4009 (BR-M1.14) |
| Đóng kết nối | Kết nối tương tác đóng (tải lại trang, mất mạng, bị thay bằng kết nối mới) thì shell của kết nối đó bị dừng, chương trình chạy ở tiền cảnh nhận SIGHUP như khi ngắt SSH; tiến trình đã chạy nền (`nohup`, dịch vụ) không bị ảnh hưởng. Shell ghi PID vào `/run/crucible/term-<mã>` để M1 dừng đúng shell |
| Xem trực tiếp | Đầu ra của kết nối tương tác được phát cho các kết nối xem trong cùng tiến trình. Khi mới kết nối, người xem nhận 64 KB đầu ra gần nhất. Không dùng `tmux` trong môi trường vì học viên có thể thoát hoặc dừng tiến trình đó |
| Shell thoát | Học viên gõ `exit`: mở shell mới trong cùng kết nối; phím gõ trong lúc mở lại bị bỏ, kết nối không đóng |
| Kích thước khung | Khung từ kết nối tương tác tối đa 1 MiB (dán đoạn văn bản dài) |
| Phiên kết thúc | Mọi kết nối của phiên bị đóng; kết nối đến sau (vé còn hạn) bị đóng với mã 4004 |
| Ghi phiên | Mọi phiên có kết nối tương tác được ghi (spec 009). Đầu ra (sự kiện `o`), đổi kích thước (`r`) và đầu vào với phiên `recordInput` (`i`) ghi theo asciicast v2, thời gian tính từ kết nối tương tác đầu tiên; tải lên SeaweedFS ngay khi đệm đạt 64 KB hoặc sau 10 giây, thành phần `recordings/<sessionId>/<số thứ tự>.part` (kho khỏe mà đệm gần đầy thì đầu ra của terminal chờ lượt tải tối đa 2 giây, kho treo thì thôi chờ; kho lỗi thì giữ đệm và thử lại với khoảng chờ tăng dần; đệm tối đa 1 MB mỗi phiên, 64 MB tổng, vượt thì bỏ phần cũ nhất); khi phiên kết thúc, ghép bằng luồng thành `recordings/<sessionId>.cast`, ghi `recordings` và phát `runtime.recording.available` trong một transaction. Mỗi bản ghi tối đa 256 MiB đầu ra, vượt thì chỉ ghi tiếp đầu vào và đổi kích thước. Khởi động lại thì ghép tiếp bản ghi còn dở |
| Tải bản ghi | `getRecording` trả đường dẫn `downloadRecording` có chữ ký HMAC-SHA256 (nhãn `recording.v1`, mã phiên, thời điểm hết hạn) hết hạn sau 5 phút; `runtime-api` kiểm chữ ký trước khi tra bản ghi rồi đọc từ SeaweedFS theo luồng; SeaweedFS không mở ra ngoài |
| Thời hạn giữ | Bản ghi của phiên `EXAM` giữ `recording.examRetentionDays` ngày, phiên khác `recording.retentionDays` ngày kể từ khi phiên kết thúc (CR-DOC-01 mục 5.6) |
| Tái dựng dòng lệnh | Bộ đệm theo kết nối: ký tự in được thêm vào, `0x7f`/`0x08` xóa ký tự cuối, `Ctrl-U` xóa dòng, `\r` phát dòng; chuỗi escape bị bỏ qua. Khung nhập dài hơn 200 byte đánh dấu `pasted`. Tối đa 5 sự kiện mỗi giây mỗi phiên |
| Hoạt động | Mỗi khung nhập cập nhật thời điểm hoạt động trong bộ nhớ; ghi vào `sessions.last_activity_at` tối đa mỗi 30 giây |
| Dừng có kiểm soát | Nhận SIGTERM: ngừng nhận kết nối mới, gửi `closing` mã 4010 cho mọi kết nối, đẩy phần bản ghi còn đệm, thoát sau tối đa 20 giây. Giao diện lấy vé mới và kết nối lại; môi trường của phiên không bị ảnh hưởng |

## 7. Mô hình dữ liệu (CSDL `runtime`)

```mermaid
erDiagram
    quota_accounts ||--o{ sessions : "quota_account_ref"
    quota_accounts ||--o{ quota_accounts : "parent_ref"
    quota_accounts ||--o{ reservations : "quota_account_ref"
    quota_accounts ||--o{ usage_ledger : ""
    sessions ||--o| usage_ledger : ""
    sessions ||--o{ terminal_tickets : ""
    sessions ||--o{ view_access_log : ""
    sessions ||--o{ resource_violations : ""
    sessions ||--o| recordings : ""
    reservations ||--o{ sessions : "reservation_ref"
    settings ||--o{ settings_history : ""

    sessions {
        uuid id PK
        uuid owner_user_id
        text priority
        text profile
        text image
        text network
        text quota_account_ref
        text reservation_ref
        jsonb labels
        text phase
        text end_reason
        bigint last_sequence
        timestamptz created_at
        timestamptz admitted_at
        timestamptz ready_at
        timestamptz expires_at
        timestamptz ended_at
        timestamptz last_activity_at
        int used_minutes
        text container_id
        bigint memory_peak_bytes
        bool oom_killed
        bigint capacity_bytes
        bool reserved_slot
    }
    quota_accounts {
        text ref PK
        text parent_ref FK
        int weekly_minutes
        int max_concurrent_sessions
        int monthly_reservation_slot_hours
    }
    usage_ledger {
        bigint id PK
        text quota_account_ref FK
        uuid session_id UK
        date week_start
        int minutes
        text priority
    }
    reservations {
        uuid id PK
        text reservation_ref
        text quota_account_ref FK
        text root_ref FK
        bigint slot_cost_bytes
        numeric slot_hours
        date budget_month
        text profile
        int slots
        timestamptz starts_at
        timestamptz ends_at
        text[] prepull_images
        text[] capabilities
        timestamptz cancelled_at
        timestamptz closed_at
        int lead_minutes
    }
    terminal_tickets {
        bytea token_hash PK
        uuid session_id FK
        text mode
        uuid user_id
        timestamptz expires_at
        timestamptz used_at
    }
    view_access_log {
        bigint id PK
        uuid session_id FK
        uuid viewer_user_id
        timestamptz issued_at
    }
    recordings {
        uuid session_id PK
        timestamptz started_at
        int parts
        timestamptz finished_at
        int duration_seconds
        bigint size_bytes
        timestamptz deleted_at
    }
    resource_violations {
        uuid id PK
        uuid session_id FK
        uuid owner_user_id
        text priority
        timestamptz detected_at
        numeric cpu_ratio
        text action
    }
    settings {
        text key PK
        numeric value
        timestamptz updated_at
        uuid updated_by
    }
    settings_history {
        bigint id PK
        text key FK
        numeric old_value
        numeric new_value
        timestamptz changed_at
        uuid changed_by
    }
```

`reservations.prepull_images` lưu trường `warmImages` của hợp đồng. `reservation_ref` duy nhất trong các đặt trước chưa
hủy; `root_ref` và `budget_month` chốt tài khoản gốc và tháng tính ngân sách (BR-M1.20). Bảng `settings` chỉ chứa tham số đã được sửa; tham
số chưa sửa dùng mặc định trong mã, cùng với khoảng hợp lệ và mô tả.

Bảng hạ tầng: `idempotency_keys`, `outbox`, `inbox` (CR-DOC-03 mục 3.3, 5.2).

## 8. Sự kiện

| Sự kiện | Phát / nhận | Xử lý |
|---|---|---|
| `runtime.session.*`, `runtime.terminal.*`, `runtime.recording.available` | Phát | Theo mục 5.4 và mục 6; `runtime.session.resource-alert` theo BR-M1.23, BR-M1.24 |
| `content.lab.published` | Nhận | Kéo sẵn image của bài lab lên máy phiên |
| `learning.exam.closed` | Nhận | Kết thúc sớm đặt trước có `reservationRef` tương ứng |

Tạo đặt trước cũng kéo sẵn các image trong `warmImages`. Sự kiện được nhận từ hàng đợi quorum `runtime.events` theo
CR-DOC-03 mục 5.2. Hàng đợi quorum của RabbitMQ 4 không tăng `x-delivery-count` khi tin bị trả lại để giao lại, nên M1 đếm
số lần thử lại bằng header `x-crucible-retry`: hết khoảng chờ thì phát lại tin kèm số lần mới rồi xác nhận tin cũ; quá 5
lần thì chuyển `runtime.events.dlq`. Tin bị giao trùng khi dịch vụ dừng giữa hai bước được bảng `crucible_inbox` loại.

Truy vết (ADR-0012): yêu cầu REST mang header `traceparent` thì M1 giữ mã truy vết, tạo span mới; yêu cầu không có hoặc
sai định dạng thì M1 tạo mã mới. Mã truy vết có trong log JSON (`trace_id`), trong trường `traceId` của lỗi RFC 9457 và
trong thuộc tính `traceparent` của sự kiện sinh ra khi xử lý yêu cầu. Sự kiện nhận được xử lý tiếp với mã truy vết của
nó. Sự kiện sinh ra ngoài luồng xử lý yêu cầu không có `traceparent`: tác vụ định kỳ (hết hạn, nhàn rỗi) và bước dựng
môi trường chạy nền sau khi phiên được cấp (`runtime.session.ready`, `runtime.session.failed`).

## 9. Giao diện

| Màn hình, thành phần | Vai trò | Nội dung |
|---|---|---|
| Thành phần `<Terminal sessionId mode>` | Học viên, giảng viên, `ADMIN` | xterm.js; lấy vé, kết nối, tự kết nối lại theo mã đóng (CR-DOC-03 mục 6); chế độ `VIEW` không gửi phím; được M2 nhúng vào trang làm bài, M3 nhúng vào trang giám sát, SCR-40 dùng cho phòng thử và xem trực tiếp (`web/src/modules/runtime/components/Terminal.tsx`) |
| Thanh trạng thái phiên | Học viên, `ADMIN` | Pha, thời gian còn lại, vị trí hàng đợi, gia hạn, cảnh báo không hoạt động, cảnh báo dùng CPU bất thường (`SessionStatusBar.tsx`) |
| Trình phát bản ghi | `ADMIN`, giảng viên | asciinema-player phát bản ghi asciicast qua đường dẫn của `getRecording` (`RecordingPlayer.tsx`) |
| Quản trị phiên và sức chứa (SCR-40, spec 015) | `ADMIN` | Thẻ tóm tắt: trạng thái kết nối máy phiên, bộ nhớ, sức chứa theo mức tài nguyên. Các tab: phiên (lọc, sắp theo CPU, xem trực tiếp, kết thúc qua hộp xác nhận), hàng đợi, đặt trước theo tuần (tạo, đổi số chỗ, hủy, khung giờ gợi ý), lần phát hiện dùng CPU bất thường, phòng thử (quản trị viên tự tạo phiên, dùng terminal, xem lại bản ghi để trình diễn M1 độc lập với M2, M3). Tự làm mới 10 giây. Trần hạn mức của giảng viên ở trang hạn mức giảng viên (dòng dưới) |
| Hạn mức giảng viên (phần hạn mức của SCR-41, spec 017) | `ADMIN` | `/admin/quotas`: trần giờ máy mỗi tuần, phiên đồng thời, chỗ × giờ đặt trước mỗi tháng của từng tài khoản gốc (`instructor:<mã người dùng>`), mức đã dùng, phần đã chia cho lớp (chỉ xem); sửa trần, thêm trần cho giảng viên với giá trị mặc định `quota.default*`; tài khoản, vai trò quản lý trên Keycloak |
| Phục vụ trình diễn (spec 018, #106) | `ADMIN` | Chỉ để trình diễn và kiểm chứng M1 khi chưa có giao diện của M2, M3; học viên, giảng viên dùng cùng chức năng qua giao diện của M2, M3. Phòng thử: phần "Nâng cao" (mạng `mirror`, `NET_ADMIN`, tệp khởi tạo, `setup`, `cpuIntensive`), khung lệnh kiểm tra (`execInSession` trên phiên thử của chính mình, nhãn `sandbox: admin`). Tab Phiên và Phòng thử: nhật ký sự kiện `runtime.*` và sổ giờ máy (`listSessionEvents`). Form đặt trước: xem trước sức chứa (`getCapacity`) |

## 10. Tác vụ định kỳ

Mọi tác vụ chạy trong `runtime-api`.

| Tác vụ | Chu kỳ | Nội dung |
|---|---|---|
| Vòng xếp hàng | 5 giây và theo sự kiện | Mục 5.2 |
| Hết hạn và không hoạt động | 15 giây | Chuyển `EXPIRING`, `TERMINATED`; cảnh báo không hoạt động |
| Lấy mẫu tài nguyên | 15 giây | Bộ nhớ cao nhất, tỉ lệ CPU; xét BR-M1.22–BR-M1.24 (mục 5.5) |
| Theo dõi máy phiên | 10 giây | Đọc `docker info` (hạn 5 giây): lấy tổng bộ nhớ cho mục 5.1 và xét BR-M1.11; nhận sự kiện container dừng (BR-M1.17) |
| Đối soát và dọn tài nguyên mồ côi | 60 giây | Mục 3.3, BR-M1.12; cập nhật `crucible_orphan_resources` |
| Chuyển tiếp outbox | 1 giây | CR-DOC-03 mục 5.2 |
| Dọn vé, khóa lặp lại an toàn, outbox, inbox | 1 giờ | Xóa bản ghi quá hạn (outbox đã gửi và inbox sau 7 ngày) |
| Tải phần bản ghi phiên | 1 giây | Tải phần đủ 64 KB hoặc 10 giây (mục 6) |
| Ghép bản ghi phiên còn dở | 5 phút | Bản ghi của phiên đã kết thúc chưa ghép (lần ghép trước lỗi) |
| Xóa bản ghi phiên quá hạn | 1 giờ | Theo `recording.*` (mục 6) |

### 10.1. Chỉ số

`runtime-api` phát các chỉ số của CR-DOC-04 mục 7.2 tại `METRICS_PORT` (spec 011). Chỉ số trạng thái (`crucible_sessions`,
`crucible_session_queue_length`, `crucible_capacity_bytes`, `crucible_capacity_slots`, `crucible_lab_up`,
`crucible_outbox_lag_seconds`) được đọc lúc Prometheus lấy mẫu trong một transaction chỉ đọc không giữ khóa sức chứa;
đọc lỗi thì không phát các chuỗi này và `crucible_metrics_snapshot_error` bằng 1. `crucible_lab_up` theo lần đọc bộ nhớ
của máy phiên gần nhất (10 giây). `crucible_session_ready_seconds` đo từ `admitted_at` tới khi dựng xong môi trường; phiên dựng lỗi hoặc quá hạn được đếm
bằng `crucible_session_provision_failed_total`. Chuỗi của các bộ đếm và histogram có tập nhãn cố định được tạo sẵn với
giá trị 0 để `rate()`, `increase()` không bỏ sót mẫu đầu sau khởi động.
Chỉ số yêu cầu API mang `operationId` của hợp đồng; yêu cầu bị từ chối trước khi tới operation mang `none`. Nhãn
không chứa mã phiên hay mã người dùng.

## 11. Kiểm thử

| Mức | Công cụ | Phạm vi |
|---|---|---|
| Đơn vị | `go test` | Tính chỗ, thứ tự xếp hàng, quy tắc đặt trước, tính giờ máy, tái dựng dòng lệnh |
| Tích hợp | Testcontainers (PostgreSQL, RabbitMQ, SeaweedFS), Docker thật (runc) | Luồng HTTP và WebSocket, outbox, vé, hạn mức và đặt trước đồng thời, đối soát, mất kết nối máy phiên (trình điều khiển giả lập) |
| Hợp đồng | Schemathesis | Khớp `contracts/runtime-api.yaml` |
| Môi trường chuẩn | Bộ kiểm thử cách ly, script đo | I1–I12 với `runsc`; thời gian sẵn sàng, độ trễ terminal (Q1–Q3) |

| Tiêu chí, quy tắc | Kiểm thử |
|---|---|
| AC-R1.1, AC-R1.2 | Script đo thời gian sẵn sàng trên môi trường chuẩn (S2) |
| AC-R1.3, BR-M1.1 | Tích hợp: 10 yêu cầu đồng thời của một học viên, đúng một thành công |
| AC-R2.1, BR-M1.4, BR-M1.5 | Đơn vị: thứ tự cấp, không dừng phiên đang chạy |
| AC-R2.2, BR-M1.6, BR-M1.7 | Đơn vị và tích hợp: đặt trước; hai đặt trước đồng thời không cùng vượt giới hạn |
| AC-L2.13, BR-M1.28 | Tích hợp: tăng chỗ vượt sức chứa hoặc ngân sách bị từ chối và giữ nguyên; giảm dưới số chỗ đang dùng bị từ chối; giảm trước giờ bắt đầu hoàn lại ngân sách |
| AC-R2.4, AC-R2.5, AC-R2.9, BR-M1.2, BR-M1.3, BR-M1.10 | Tích hợp: sổ hạn mức; phiên chưa kết thúc giữ chỗ, cắt thời hạn và gia hạn, tạo phiên và gia hạn đồng thời không vượt trần |
| AC-R2.6–AC-R2.8, BR-M1.18–BR-M1.21 | Tích hợp: chia hạn mức đồng thời cho hai lớp cùng giảng viên không vượt trần; ngân sách đặt trước theo tháng; quyền ghi theo scope |
| AC-R3.1, BR-M1.13 | Tích hợp: dùng lại vé, vé hết hạn, vé của người khác |
| AC-R4.1, BR-M1.11 | Tích hợp với trình điều khiển giả lập mất kết nối; môi trường chuẩn: dừng Docker Engine trên `cr-lab` (thí nghiệm CH1) |
| AC-R4.2, BR-M1.12 | Tích hợp: container mồ côi bị xóa, container bị xóa ngoài `runtime-api` |
| AC-R5.1–AC-R5.4, BR-M1.22–BR-M1.25 | Đơn vị: trung bình trượt và chuyển trạng thái cảnh báo với chuỗi mẫu giả lập; môi trường chuẩn: kiểm thử cách ly I10 |
| AC-C1.9, BR-M1.26 | Đơn vị: dựng cấu hình container theo capability; tích hợp: capability ngoài danh sách bị từ chối; môi trường chuẩn: `ip addr add`, `ip route add` chạy được khi khai báo, kiểm thử cách ly I12 |
| BR-M1.15 | Tích hợp: `runtime-api` không khởi động khi Docker không có runtime `runsc` mà cấu hình yêu cầu |
| AC-P1.1–AC-P1.4, BR-M1.27 | Tích hợp: sửa tham số bằng vai trò khác `ADMIN` bị từ chối; giá trị ngoài khoảng bị từ chối; sau khi giảm `queue.timeoutMinutes`, phiên chờ mới bị hủy theo giá trị mới trong vòng 60 giây; lịch sử ghi đủ giá trị cũ và mới |
| BR-M1.29 | Tích hợp: `setup` khởi động dịch vụ nền không chuyển hướng vẫn làm lệnh dựng trả về đúng hạn và dịch vụ còn chạy; `setup` có lệnh thất bại ở giữa làm phiên `FAILED` với lý do `PROVISION_FAILED`; `setup` kết thúc bằng dịch vụ ở tiền cảnh làm phiên `FAILED` với lý do `PROVISION_FAILED`, chi tiết nêu quá hạn; chi tiết lỗi không vượt 4 KiB cuối của nhật ký |
| BR-M1.30 | Tích hợp: lệnh gọi chương trình không có trong bộ công cụ trả `invalidCommand = true` và mã thoát 127; lệnh kiểm tra để lại tiến trình nền không còn tiến trình nào sau khi trả về; lệnh khôi phục khởi động dịch vụ bằng `&` thì dịch vụ còn chạy sau khi trả về; đầu ra in trước khi thoát không bị cắt |
| BR-M1.31 | Tích hợp: `/proc/1/comm` trong môi trường là tiến trình khởi tạo của Docker, không phải `ENTRYPOINT` của image; sau khi lệnh exec để lại tiến trình nền kết thúc, môi trường không còn tiến trình chưa được thu dọn |
| BR-M1.32 | Đơn vị và tích hợp: dời khung giờ sang khoảng chồng lấn một phần với chính nó không bị từ chối vì chính đặt trước đó; khung mới vượt sức chứa hoặc ngân sách bị từ chối và khung cũ giữ nguyên; dời sang tháng khác chuyển chỗ × giờ sang tháng mới; đổi sau `startsAt` − `reservation.leadMinutes` trả `RESERVATION_STARTED` |

## 12. Cấu hình

Cấu hình triển khai qua biến môi trường. Tham số nghiệp vụ (`queue.*`, `reservation.*`, `quota.default*`,
`cpuAbuse.*`) là tham số hệ thống do quản trị viên sửa qua `/v1/settings` (BR-M1.27, CR-DOC-01 mục 5.6).

| Biến | Ý nghĩa | Mặc định |
|---|---|---|
| `RUNTIME_DRIVER` | Trình điều khiển môi trường; hiện chỉ có `docker` | `docker` |
| `DOCKER_HOST` | Docker Engine của máy phiên; môi trường chuẩn dùng `ssh://crucible@cr-lab`. Moby client không hỗ trợ `ssh://`; với lược đồ này `runtime-api` tự kết nối bằng `ssh -T -- <đích> docker system dial-stdio` (S1) | Socket cục bộ |
| `SESSION_RUNTIME` | Runtime của container phiên (BR-M1.15) | `runc` (môi trường chuẩn: `runsc`) |
| `LAB_RESERVED_MEMORY` | Bộ nhớ của máy phiên không dùng cho phiên (mục 5.1) | `2GiB` |
| `SANDBOX_OVERHEAD_MEMORY` | Bộ nhớ cộng thêm vào giới hạn của container cho sandbox gVisor (mục 3.1) | `0` (môi trường chuẩn: `80MiB`, thử nghiệm S5) |
| `LAB_LOST_AFTER` | Thời gian Docker Engine không phản hồi trước khi coi máy phiên mất kết nối (BR-M1.11); cộng chu kỳ theo dõi 10 giây không vượt 60 giây của AC-R4.1 | `45s` |
| `MIRROR_CONTAINER` | Tên container máy chủ gói nội bộ trên máy phiên; rỗng thì phiên `mirror` dùng mạng `bridge` (máy phát triển) | Rỗng (môi trường chuẩn: `crucible-mirror`) |
| `MIRROR_NETWORK` | Mạng `internal` chứa máy chủ gói, nơi bộ chuyển tiếp của từng phiên nối vào (mục 3.2) | `crucible-mirror-net` |
| `DB_URL` | Kết nối CSDL `runtime` | `postgres://runtime:runtime-dev@localhost:5432/runtime` |
| `AMQP_URL` | Kết nối RabbitMQ | `amqp://crucible:rabbitmq-dev@localhost:5672/` |
| `OIDC_ISSUER`, `OIDC_AUDIENCE` | Xác thực token | `http://localhost:8180/realms/crucible`, `runtime-api` |
| `OIDC_JWKS_URL` | Địa chỉ JWKS khi dịch vụ không tới được Keycloak qua địa chỉ issuer (chạy trong container) | `<OIDC_ISSUER>/protocol/openid-connect/certs` |
| `S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY` | Lưu bản ghi; `S3_ENDPOINT` rỗng thì tắt ghi phiên (máy phát triển) | Rỗng, `recordings` (môi trường chuẩn: `http://seaweedfs:8333`) |
| `RECORDING_URL_KEY` | Khóa ký đường dẫn tải bản ghi, ít nhất 32 byte khi bật ghi phiên (bí mật) | |
| `PUBLIC_BASE_URL` | Địa chỉ công khai của `runtime-api`, dùng trong đường dẫn tải bản ghi | `http://localhost:8081` (môi trường chuẩn: `https://<miền>/api/runtime`) |
| `SETUP_TIMEOUT` | Thời hạn setup | `60s` |
| `PROVISION_TIMEOUT` | Thời hạn dựng môi trường, gồm kéo image và setup | `5m` |
| `SESSION_ALLOWED_CAPABILITIES` | Capability được cấp cho bài lab khai báo (BR-M1.26); chỉ đặt khi phiên chạy `runsc` | Rỗng (môi trường chuẩn: `NET_ADMIN`) |
| `SESSION_IMAGE_PREFIXES` | Tiền tố image bài lab được phép, mỗi tiền tố kết thúc bằng `/` (sai thì dịch vụ không khởi động); image khác bị từ chối với 422 `ENVIRONMENT_NOT_ALLOWED` | `ghcr.io/nhatminh0311/crucible-labs/` |
| `TOOLS_IMAGE` | Image bộ công cụ kiểm tra | `ghcr.io/nhatminh0311/crucible/tools:1.2.0` |
| `PORT` | Cổng HTTP | `8081` |
| `METRICS_PORT` | Cổng phục vụ `GET /metrics` (Prometheus), chỉ trong mạng nội bộ của compose; Caddy chuyển mọi đường dẫn `/api/runtime/*` tới `PORT` nên chỉ số không đặt ở cổng đó; cổng bị chiếm thì dịch vụ dừng lúc khởi động; `0` thì tắt | `9464` |
| `EVENTS_EXCHANGE`, `EVENTS_SOURCE` | Exchange và `source` của sự kiện | `crucible.events`, `/crucible/runtime-api` |
| `TERMINAL_PUBLIC_URL` | Địa chỉ WebSocket trả trong vé terminal | `ws://localhost:8081/v1/terminal` |
| `TERMINAL_ALLOWED_ORIGINS` | Origin của giao diện được mở terminal | `localhost:*,127.0.0.1:*` |

## Lịch sử thay đổi

| Phiên bản | Ngày | Nội dung |
|---|---|---|
| 1.0 | 26/10/2026 | Thiết kế phiên chạy bằng container Docker với gVisor trên máy phiên riêng, một bản `runtime-api` gồm API, vòng phiên và terminal |
| 1.1 | 27/10/2026 | Kết quả thử nghiệm S1: kết nối SSH do `runtime-api` thực hiện, shell của terminal qua `script`, `tar --no-same-owner`, giới hạn lớp ghi |
| 1.2 | 27/10/2026 | BR-M1.29 lớp bọc bộ mô tả tệp cho `setup`; BR-M1.30 mã thoát 126, 127 và dọn nhóm tiến trình của lệnh exec; ghi chú luồng exec ghép kênh |
| 1.3 | 28/10/2026 | BR-M1.31 tiến trình khởi tạo của container do M1 đặt |
| 1.4 | 12/11/2026 | BR-M1.32 đổi khung giờ của đặt trước (runtime-api 1.2.0) |
| 1.5 | 09/12/2026 | Kết quả thử nghiệm S4: BR-M1.29 chạy `setup` với `sh -e`; BR-M1.30 chỉ dọn nhóm tiến trình của lệnh kiểm tra; BR-M1.31 cách tính suất dưới `runsc` |
| 1.6 | 11/12/2026 | Hiện thực gVisor (#13): BR-M1.29 `setup` quá hạn là `PROVISION_FAILED` theo `EndReason` của hợp đồng; phiên `mirror` dùng bộ chuyển tiếp chạy gVisor cho mỗi phiên thay cho nối máy chủ gói vào mạng phiên, tên `mirror` qua `/etc/hosts`, tệp cấu hình apt, chi phí sức chứa của bộ chuyển tiếp; lớp bọc exec tự canh thời hạn thay cho `timeout` của BusyBox và dọn nhóm tiến trình của `CHECK`; lệnh shell khi image thiếu `script`, `bash` |
| 1.7 | 12/12/2026 | Hiện thực hàng đợi, hạn mức, đặt trước (#19, #21): BR-M1.6 cấp phiên xét đặt trước trong thời gian dự kiến của phiên; BR-M1.19 tính cả phiên chờ; BR-M1.21 tài khoản chưa có được tạo với giá trị mặc định, hai cấp; mục 5.1 chi phí chỗ gồm bộ chuyển tiếp, khóa advisory; mục 5.2 phiên chờ chặn phiên thấp ưu tiên hơn; mục 8 đếm số lần thử lại |
| 1.8 | 16/12/2026 | Review toàn bộ M1: bộ công cụ gắn tại `/.crucible-bin` (bộ công cụ 1.2.0, liên kết cứng), script của exec đi qua stdin; BR-M1.21 tài khoản gốc đã có chỉ ADMIN ghi |
| 1.9 | 16/12/2026 | Mục 12: `SANDBOX_OVERHEAD_MEMORY` 80 MiB trên môi trường chuẩn theo thử nghiệm S5; image chuyển sang `ghcr.io/nhatminh0311` |
| 1.10 | 16/12/2026 | Sửa theo review toàn bộ M1: mục 3.1 tệp đánh dấu của volume bộ công cụ, mục 6 đóng kết nối terminal dừng shell; BR-M1.21: `runtime.quota.write` nhận tài khoản lớp tự tạo làm tài khoản con; tạo đặt trước khóa tài khoản trước tài khoản gốc; kiểm tra giờ máy của tài khoản gốc theo phần trần chưa chia (BR-M1.18) |
| 1.11 | 16/12/2026 | Sửa theo review toàn bộ M1 (nhóm P2): mục 3.3 đối soát khi khởi động (phiên `PROVISIONING`, container đã dừng, bộ chuyển tiếp và mạng mồ côi); mục 6 terminal; mục 8 truy vết `traceparent`; mục 12 `SESSION_IMAGE_PREFIXES` kết thúc bằng `/` |
| 1.12 | 16/12/2026 | Ghi phiên (spec 009, #14): mục 6 ghi phiên, tải bản ghi, thời hạn giữ; mục 7 bảng `recordings`; mục 10 tác vụ tải phần, xóa bản ghi quá hạn; mục 12 `S3_*`, `RECORDING_URL_KEY`, `PUBLIC_BASE_URL`; thư viện `minio-go` |
| 1.13 | 16/12/2026 | Mục 10.1 chỉ số Prometheus (spec 011, #17); mục 12 `METRICS_PORT` |
| 1.14 | 17/12/2026 | Hiện thực tham số hệ thống (spec 012, #20): mục 7 cột `reservations.lead_minutes` chốt `reservation.leadMinutes` khi tạo, BR-M1.32 dùng giá trị đã chốt; BR-M1.27 bộ nhớ đệm giữ giá trị khi CSDL lỗi, khóa không có trả 404, giá trị không nguyên trả 422, sửa trùng không ghi lịch sử, tuần tự hóa các lần sửa |
| 1.15 | 17/12/2026 | Hiện thực giám sát dùng CPU bất thường (spec 013, #22): BR-M1.9, BR-M1.23 gỡ cảnh báo bằng `warning-cleared`, xét lại sau một cửa sổ mới; mục 5.5 số đo CPU, trạng thái trong bộ nhớ |
| 1.16 | 17/12/2026 | Hiện thực mất máy phiên và đối soát định kỳ (spec 014, #23): BR-M1.11 phiên đang dựng `FAILED`, phiên chờ giữ trong hàng đợi, `LOST` thành `TERMINATED` `NODE_LOST` khi kết nối lại; BR-M1.12 giữ tài nguyên của phiên đang dựng |
| 1.17 | 17/12/2026 | Mục 9: SCR-40 và phòng thử, thành phần Terminal, thanh trạng thái phiên, trình phát bản ghi (spec 015, #24) |
| 1.18 | 17/12/2026 | Mục 9: trang hạn mức giảng viên, phần hạn mức của SCR-41 (spec 017, #102) |
| 1.19 | 17/12/2026 | Mục 9: các phần phục vụ trình diễn M1 độc lập (spec 018, #106) |
| 1.20 | 17/12/2026 | BR-M1.2, BR-M1.3, BR-M1.10: phiên `PRACTICE` chưa kết thúc giữ chỗ trong trần giờ máy; cắt thời hạn và số phút gia hạn về phần còn lại; sổ không vượt thời hạn cộng gia hạn (spec 019, #113) |
