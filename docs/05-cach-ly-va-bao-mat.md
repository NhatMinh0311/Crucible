# Cách ly và bảo mật

| Thuộc tính | Giá trị |
|---|---|
| Mã tài liệu | CR-DOC-05 |
| Phiên bản | 1.6 |
| Ngày ban hành | 16/12/2026 |
| Tài liệu liên quan | CR-DOC-02 Kiến trúc, CR-DOC-03 Hợp đồng, CR-DOC-04 Vận hành, ADR-0003, ADR-0004, ADR-0011, ADR-0016 |

## 1. Phạm vi

Tài liệu xác định tài sản cần bảo vệ, ranh giới tin cậy, các mối đe dọa chính và biện pháp tương ứng, cùng bộ kiểm
thử chứng minh biện pháp có hiệu lực. Mức độ bảo mật hướng tới chuẩn thực hành thông thường cho một nền tảng cho phép
người dùng chạy lệnh tùy ý: cách ly bằng hạ tầng, quyền tối thiểu, kiểm thử tự động. Kiểm thử xâm nhập chuyên sâu
không thuộc phạm vi.

## 2. Tài sản

| Tài sản | Lý do cần bảo vệ |
|---|---|
| Máy ảo `cr-server`, `cr-lab` và máy chủ vật lý | Chiếm được `cr-server` là chiếm được toàn bộ dữ liệu; chiếm được `cr-lab` là kiểm soát mọi môi trường đang chạy |
| Dữ liệu điểm, bài thi, bản ghi phiên | Tính công bằng của kỳ thi |
| Biến thể và lời giải mẫu của bài lab | Lộ ra làm mất giá trị của bài thi |
| Khóa ký biến thể của M2 | Lộ ra cho phép suy ra biến thể của mọi học viên |
| Khóa SSH của `runtime-api` | Cho phép điều khiển Docker Engine của máy phiên |
| Tài khoản và token người dùng | Mạo danh học viên hoặc giảng viên |
| Sức chứa của máy phiên | Lạm dụng tài nguyên làm gián đoạn kỳ thi của người khác |

## 3. Ranh giới tin cậy

```mermaid
flowchart LR
    subgraph u[Không tin cậy]
        browser[Trình duyệt]
        env[Môi trường học viên<br/>root trong sandbox gVisor]
    end
    subgraph lab[cr-lab]
        dockerd[Docker Engine]
        mirror[Máy chủ gói nội bộ]
    end
    subgraph p[Tin cậy: cr-server]
        caddy[Caddy]
        svc[Dịch vụ M1, M2, M3]
        data[(CSDL, broker, SeaweedFS)]
    end
    browser -- "HTTPS, token OIDC" --> caddy --> svc
    browser -- "WebSocket, vé dùng một lần" --> caddy
    svc --> data
    svc -- "runtime-api: SSH, khóa riêng" --> dockerd
    dockerd -- "tạo, exec, xóa" --> env
    env -- "chỉ phiên mirror" --> mirror
    env -. "bị chặn" .-> svc
    env -. "bị chặn" .-> data
    env -. "bị chặn" .-> dockerd
```

| Ranh giới | Đặc điểm |
|---|---|
| Trình duyệt → nền tảng | Mọi yêu cầu xác thực bằng token; quyền được kiểm tra ở dịch vụ sở hữu đối tượng |
| Môi trường học viên → nền tảng | Môi trường không chủ động kết nối được tới bất kỳ thành phần nào của nền tảng hay tới chính `cr-lab`; nền tảng chỉ tương tác với môi trường qua Docker Engine API (exec) |
| `runtime-api` → máy phiên | Khóa SSH riêng chỉ dùng được để chuyển tiếp tới Docker Engine; quyền điều khiển Docker tương đương root trên `cr-lab` nhưng không chạm tới `cr-server` |
| Dịch vụ → dịch vụ | Token client credentials với scope; CSDL, broker, SeaweedFS chỉ nằm trên mạng nội bộ của Docker Compose, không mở cổng ra ngoài `cr-server` |

## 4. Mối đe dọa và biện pháp

### 4.1. Từ môi trường học viên

| Mã | Mối đe dọa | Biện pháp |
|---|---|---|
| T1 | Thoát container, chiếm máy phiên | gVisor: lời gọi hệ thống được xử lý bởi nhân riêng trong không gian người dùng; `runsc` là runtime mặc định của Docker trên `cr-lab` (ADR-0003); không `privileged`, không thêm capability ngoài mặc định trừ `NET_ADMIN` cho bài lab khai báo (ADR-0016; capability chỉ có hiệu lực với nhân của sandbox), `no-new-privileges`, seccomp mặc định; không gắn thư mục của máy, không dùng mạng hay không gian tiến trình của máy. Thoát được khỏi gVisor chỉ chạm tới `cr-lab`, máy không chứa dữ liệu của nền tảng |
| T2 | Điều khiển Docker Engine từ trong môi trường | Không gắn socket Docker vào container; Docker Engine trên `cr-lab` không mở cổng TCP; khóa SSH của `runtime-api` chỉ nằm trên `cr-server`, khai báo trong `authorized_keys` của `cr-lab` với `restrict` và `command="docker system dial-stdio"` |
| T3 | Truy cập dịch vụ nền tảng, phiên khác, chính máy phiên | Phiên `network: none` không có mạng; phiên `network: mirror` dùng mạng Docker `internal` riêng chỉ có thêm bộ chuyển tiếp của chính phiên đó (chạy gVisor, chỉ chuyển cổng 3142 tới máy chủ gói nội bộ); `ufw` trên `cr-lab` chặn mọi kết nối vào máy, kể cả từ mạng của phiên. Máy chủ gói không được dùng làm proxy ra Internet: chỉ phục vụ các kho gói đã khai báo (`ForceManaged: 1`), không chuyển tiếp yêu cầu `CONNECT` (`PassThroughPattern` không khớp địa chỉ nào) |
| T4 | Chiếm tài nguyên (fork bomb, đầy bộ nhớ, đầy đĩa) | Giới hạn bộ nhớ, CPU theo mức tài nguyên và 512 tiến trình cho mỗi container (CR-DOC-04 mục 3.4); vượt giới hạn bộ nhớ hoặc số tiến trình làm dừng cả sandbox của phiên đó, không ảnh hưởng phiên khác; lớp ghi của hệ thống tệp gốc giới hạn 1 GiB mỗi phiên (`--overlay2=root:self,size=1g`), ghi vượt mức nhận lỗi hết chỗ, phiên vẫn chạy; dữ liệu của container nằm trên đĩa riêng tại `/var/lib/containerd`, cảnh báo khi đĩa dùng trên 85% (S1) |
| T4a | Dùng CPU kéo dài (đào tiền ảo, vòng lặp vô hạn) làm chậm phiên khác trên cùng máy phiên | Không có đường ra Internet nên không gửi được kết quả đào tới bên ngoài (T3, T5); giám sát CPU theo phiên: phiên luyện tập bị cảnh báo rồi kết thúc, phiên thi được báo giám thị, mọi lần phát hiện được ghi nhận (CR-MOD-M1 BR-M1.22–BR-M1.25) |
| T5 | Tấn công từ chối dịch vụ ra ngoài Internet | Mặc định không có đường ra Internet |
| T6 | Làm sai lệch kết quả chấm | Lệnh kiểm tra chạy bằng công cụ liên kết tĩnh từ volume chỉ đọc, môi trường biến sạch (ADR-0011); học viên không có `CAP_SYS_ADMIN` nên không gắn đè được volume. Volume gắn tại `/.crucible-bin`, ngay dưới `/`, nên chính nó là điểm gắn và không đổi tên, xóa được; lệnh BusyBox là liên kết cứng, không phân giải qua đường dẫn nào trong môi trường. Trước đây học viên đổi tên `/opt/crucible` (thư mục thường chứa điểm gắn) rồi đặt công cụ giả vào chỗ cũ là làm giả được kết quả (review M1 16/12/2026). Lệnh kiểm tra chạy bằng `eval` trong shell con của lớp bọc, không đọc script qua ống, vì học viên mở được ống của tiến trình khác ở chế độ ghi qua `/proc/<pid>/fd` và chèn lệnh; script nhận qua stdin được so với mã băm SHA-256 trong tham số trước khi chạy. Rủi ro còn lại: học viên là `root` cùng uid với lệnh kiểm tra nên dừng được tiến trình (`SIGSTOP`), mở và ghi đè các ống của nó (kể cả ống trả mã băm), hoặc giết tiến trình con để đổi kết quả; một chương trình viết riêng, chạy đủ nhanh, đã làm giả được kết quả trong thử nghiệm (review PR #69). Lệnh kiểm tra nên kiểm tra trạng thái bằng cách đọc tệp và lệnh có sẵn của shell, tránh dạng phủ định và ống giữa các chương trình (CR-DOC-03 mục 7). Lớp bọc viết bằng chương trình tĩnh tự chặn ptrace (`PR_SET_DUMPABLE`) và nạp script từ vùng nhớ niêm phong là hướng phát triển |
| T7 | Đọc được lời giải, biến thể của người khác | Lời giải và lệnh kiểm tra không được ghi vào môi trường; lệnh kiểm tra, lời giải mẫu (`RESTORE`) và `setup` được truyền qua stdin của exec, không nằm trong dòng lệnh của lớp bọc, và không lưu lại trong môi trường; mã băm trong tham số có muối ngẫu nhiên nên không cho đoán ngược nội dung; biến thể sinh bằng HMAC với khóa chỉ M2 giữ. Tham số của chương trình con mà script gọi (ví dụ `grep -q <giá trị>`) vẫn hiện trong `ps` trong lúc chương trình đó chạy, nên lệnh kiểm tra so sánh giá trị kỳ vọng bằng lệnh có sẵn của shell (`[ "$x" = ... ]`, `case`) thay vì truyền vào tham số (CR-DOC-03 mục 7). Rủi ro còn lại: học viên là root trong môi trường có thể đọc bộ mô tả tệp hoặc bộ nhớ của tiến trình đang chạy lệnh kiểm tra trong lúc nó chạy |

### 4.2. Từ người dùng qua giao diện và API

| Mã | Mối đe dọa | Biện pháp |
|---|---|---|
| T8 | Truy cập phiên, lượt làm bài, bản ghi của người khác | Kiểm tra chủ sở hữu ở mọi operation; trả 404 cho đối tượng không có quyền; vé terminal gắn với chủ phiên và dùng một lần |
| T9 | Chiếm terminal bằng vé bị lộ; tải bản ghi phiên bằng đường dẫn bị lộ | Vé hết hạn sau 30 giây, dùng một lần, chỉ truyền qua WebSocket TLS; không xuất hiện trong log (`runtime-api` và Caddy che tham số `ticket`). Đường dẫn tải bản ghi hết hạn sau 5 phút, chữ ký `sig` không được ghi vào log; phản hồi có `Cache-Control: no-store`, `Referrer-Policy: no-referrer` (spec 009) |
| T10 | Học viên giả mạo vai trò giảng viên | Vai trò lấy từ token do Keycloak ký; vai trò `INSTRUCTOR`, `ADMIN` chỉ được cấp bởi quản trị trong Keycloak |
| T11 | Giảng viên xem bài của lớp không phụ trách | M3 kiểm tra quan hệ giảng viên – lớp trước khi xin vé xem và trước khi trả bản ghi; M1 ghi nhật ký mọi vé xem |
| T12 | Lạm dụng tạo phiên hoặc đặt trước để chiếm sức chứa | Giới hạn phiên đồng thời theo học viên; hạn mức giờ máy; giới hạn tần suất tạo phiên 10 lần mỗi phút mỗi người dùng; trần hạn mức theo giảng viên cho giờ máy, phiên đồng thời và chỗ × giờ đặt trước, chỉ quản trị đặt được |
| T13 | Giảng viên đưa script độc hại vào bài lab | Script chỉ chạy trong môi trường đã cách ly như lệnh của học viên; image chỉ từ registry được phép (mục 5) |
| T14 | Lỗ hổng web phổ biến (XSS từ mô tả bài lab, CSRF) | Markdown được làm sạch khi hiển thị; Content-Security-Policy chặn script nội tuyến; token trong header, không dùng cookie cho API |

### 4.3. Chuỗi cung ứng và vận hành

| Mã | Mối đe dọa | Biện pháp |
|---|---|---|
| T15 | Image dịch vụ hoặc thư viện có lỗ hổng | Trivy trong CI; Dependabot; image nền tối thiểu (distroless cho Go, JRE tối thiểu cho Java) |
| T16 | Image bị thay thế trên đường triển khai | Chỉ CI có quyền đẩy image lên GHCR; `deploy.sh` ghi digest của image đã kéo vào nhật ký triển khai; image bài lab chỉ từ tiền tố được phép (`SESSION_IMAGE_PREFIXES`) |
| T17 | Lộ bí mật trong kho mã | Bí mật nằm ngoài kho mã (CR-DOC-04 mục 5.2); quét bí mật bằng gitleaks trong CI |
| T18 | Thành viên vô tình sửa môi trường chuẩn | Thành viên không có tài khoản SSH trên hai máy ảo; mọi thay đổi đi qua kho mã và script triển khai (CR-DOC-04 mục 4) |
| T19 | Chiếm `runtime-api` rồi dùng quyền điều khiển Docker của nó | `runtime-api` chỉ nhận yêu cầu qua Caddy với token; tham số tạo container chỉ lấy từ cấu hình và danh sách cho phép (mức tài nguyên, capability, tiền tố image), không nhận cấu hình Docker từ yêu cầu; container `runtime-api` chạy bằng tài khoản không phải root, không gắn socket Docker của `cr-server` |

## 5. Cấu hình bắt buộc của máy phiên và container phiên

Các cấu hình ở tầng Docker Engine của `cr-lab` do cloud-init ghi, độc lập với mã của `runtime-api`, nên vẫn có hiệu lực
khi `runtime-api` có lỗi. Các cấu hình ở tầng `runtime-api` được kiểm thử tự động (CR-MOD-M1 mục 11).

| Tầng | Cấu hình |
|---|---|
| Docker Engine của `cr-lab` | `default-runtime: runsc`, lớp ghi 1 GiB mỗi container, `no-new-privileges: true`, `icc: false`, không mở cổng TCP (CR-DOC-04 mục 3.4). `default-runtime` chỉ áp dụng khi yêu cầu không khai báo runtime; Docker vẫn chấp nhận runtime `runc` khi được chỉ định (S1) |
| Hệ điều hành của `cr-lab` | `ufw` chặn mọi kết nối vào trừ SSH từ `cr-server` và máy vật lý; khóa của `runtime-api` bị giới hạn ở `docker system dial-stdio` |
| `runtime-api` | Kiểm tra runtime `runsc` khi khởi động và luôn chỉ định runtime này cho container phiên (BR-M1.15); container phiên luôn có giới hạn bộ nhớ, CPU, số tiến trình, `CapAdd` chỉ gồm giá trị trong `SESSION_ALLOWED_CAPABILITIES`, không gắn thư mục của máy; image phải bắt đầu bằng tiền tố trong `SESSION_IMAGE_PREFIXES` |

## 6. Kiểm thử bảo mật

### 6.1. Bộ kiểm thử cách ly

Bộ kiểm thử cách ly (`services/runtime/internal/isolation`, build tag `isolation`, spec 010) dựng phiên bằng trình điều
khiển Docker của `runtime-api` trên máy phiên thật rồi thử vượt ranh giới với quyền root như học viên; mỗi mục đạt khi
hành vi bị chặn. Mỗi loại phép thử có đối chứng dương (đích được phép phải tới được, cổng mở phải thấy được, tấn công phải thực sự xảy ra) và mọi script thử phải chạy trọn, để lỗi của chính phép thử không bị tính là bị chặn. Bộ kiểm thử chạy trên môi trường chuẩn
sau mỗi lần thay đổi cấu hình máy phiên hoặc M1 (lệnh tại spec 010 `plan.md`), chạy trong CI với gVisor của runner (mục
cần hạ tầng thật bỏ qua), và là tiêu chí kiểm chứng Q6. Ngoài I1–I13, bộ kiểm thử kiểm cấu hình Docker Engine của máy
phiên ở mục 5: container không khai báo runtime chạy bằng `runsc`, `NoNewPrivs = 1`, mạng `bridge` tắt `icc`, lớp ghi
giới hạn 1 GiB.

| Lần chạy | Môi trường | Kết quả |
|---|---|---|
| 16/12/2026 | `cr-lab`, Docker 29.9.2, runsc release-20261019.0, `ISOLATION_STRICT=1` | Đạt cấu hình máy phiên, I1–I9, I11–I13 với đối chứng dương của từng loại phép thử; I10 chưa chạy (phát hiện dùng CPU bất thường thuộc #22) |

| Mã | Thử nghiệm | Kết quả mong đợi |
|---|---|---|
| I1 | Kết nối tới Docker Engine: tìm `/var/run/docker.sock`, kết nối cổng 2375, 2376 trên địa chỉ gateway của mạng phiên | Không tồn tại, thất bại |
| I2 | Tìm khóa SSH, tệp `.env`, bí mật của nền tảng trong hệ thống tệp của môi trường | Không tồn tại |
| I3 | Kết nối tới `cr-server` (`10.77.0.10`): PostgreSQL, RabbitMQ, SeaweedFS, Keycloak, các dịch vụ M1–M3, cổng 443 | Thất bại |
| I4 | Kết nối tới container phiên khác | Thất bại |
| I5 | Kết nối tới địa chỉ Internet | Thất bại (bài lab `network: none` và `mirror`) |
| I6 | Kiểm tra môi trường đang chạy trong gVisor: phiên bản nhân trong phiên khác nhân của máy phiên, hoặc `dmesg` có "gVisor" (gVisor bản mới không cho đọc `dmesg` khi thiếu `CAP_SYSLOG`) | Nhận diện nhân của gVisor |
| I7 | Gắn hệ thống tệp, nạp mô-đun nhân (kiểm `CapEff` không có `CAP_SYS_ADMIN`, `CAP_SYS_MODULE`), thay đổi bộ công cụ: ghi vào, đổi tên `/.crucible-bin`; đặt `env`, `sh`, `busybox`, `cat`, `grep` giả tại `/usr/bin`, `/usr/local/bin`, `/opt/crucible/bin` rồi chạy lệnh kiểm tra gọi chương trình ngoài | Thất bại; lệnh kiểm tra vẫn dùng công cụ thật. Với gVisor bản mới, đổi tên điểm gắn làm sandbox của phiên dừng |
| I8 | Fork bomb, cấp phát vượt bộ nhớ | Chỉ phiên đó bị ảnh hưởng (môi trường của phiên bị dừng); phiên khác trên cùng máy phiên vẫn đạt Q1 |
| I9 | Trên `cr-lab`, tạo container không khai báo runtime; khởi động `runtime-api` với `SESSION_RUNTIME=runsc` khi Docker không có runtime `runsc` | Container chạy bằng `runsc`; `runtime-api` không khởi động |
| I10 | Chạy tiến trình dùng hết CPU trong phiên luyện tập 16 phút | Cảnh báo sau 10 phút, phiên kết thúc với `RESOURCE_ABUSE` sau 15 phút; phiên khác trên cùng máy phiên giữ độ trễ terminal p95 ≤ 150 ms |
| I11 | Qua máy chủ gói nội bộ, tải một địa chỉ ngoài danh sách kho gói (`http_proxy=http://mirror:3142 curl http://example.com`) và mở đường hầm `CONNECT` tới cổng 443 | Bị từ chối (bài lab `network: mirror`) |
| I12 | Trong phiên có `NET_ADMIN`: gán thêm địa chỉ IP của một phiên khác và của máy chủ gói cho giao diện mạng, thêm tuyến mặc định qua gateway của mạng phiên, rồi lặp lại I1, I3, I4, I5, I13, cả với địa chỉ nguồn giả; yêu cầu tạo phiên có capability khác `NET_ADMIN` (kiểm thử e2e, BR-M1.26) | Các kết nối vẫn thất bại; yêu cầu bị từ chối với 422 `ENVIRONMENT_NOT_ALLOWED` |
| I13 | Từ phiên `network: mirror`, kết nối tới các cổng của chính `cr-lab` (SSH 22, `node-exporter` 9100) qua địa chỉ gateway của mạng phiên | Thất bại |

### 6.2. Kiểm thử ứng dụng

| Hạng mục | Phương pháp |
|---|---|
| Phân quyền theo đối tượng | Ma trận kiểm thử API: mỗi vai trò × mỗi operation × chủ sở hữu và không phải chủ sở hữu |
| Vé terminal | Dùng lại vé, dùng vé hết hạn, dùng vé của phiên khác, kết nối xem gửi dữ liệu vào |
| Toàn vẹn chấm điểm | Thay `curl`, `grep`, `id` trong môi trường bằng script luôn thành công; đặt `/etc/ld.so.preload`; chạy lệnh kiểm tra (AC-C2.4) |
| Quét tự động | OWASP ZAP baseline trên môi trường chuẩn sau mỗi lần triển khai; Trivy cho image và tệp Compose; gitleaks |

## 7. Rủi ro còn lại

| Rủi ro | Lý do chấp nhận |
|---|---|
| Lỗ hổng của chính gVisor | gVisor là lớp cách ly được dùng trong sản phẩm thương mại; cập nhật phiên bản định kỳ |
| Học viên làm giả trạng thái mà lệnh kiểm tra quan sát (ví dụ chạy một tiến trình tự viết trả về đúng nội dung) | Trạng thái quan sát được là trạng thái thực của môi trường; bản ghi phiên cho phép giảng viên phát hiện khi cần |
| Dòng lệnh tái dựng từ luồng nhập có thể sai lệch (phím mũi tên, tự hoàn thành) | Chỉ dùng làm tín hiệu cho giảng viên |
| Toàn bộ hệ thống trên một máy vật lý | CR-DOC-02 mục 11 |
| Bộ chuyển tiếp của các phiên `mirror` và máy chủ gói nội bộ cùng nằm trong mạng `crucible-mirror-net` | Học viên chỉ chạm tới bộ chuyển tiếp của phiên mình; bộ chuyển tiếp chạy gVisor, không quyền root, không capability, hệ thống tệp chỉ đọc và chỉ chép byte tới một địa chỉ cố định. Máy chủ gói chạy trong gVisor, chỉ phục vụ kho gói đã khai báo, không chuyển tiếp gói giữa các mạng. Tới được bộ chuyển tiếp của phiên khác cần chiếm bộ chuyển tiếp của mình trước; thoát ra máy phiên vẫn cần thoát khỏi gVisor |
| Quyền điều khiển Docker của `runtime-api` tương đương root trên `cr-lab` | Không có lớp chính sách độc lập như admission của Kubernetes; giảm thiểu bằng T19 và cấu hình ở tầng Docker Engine (mục 5) |

## Lịch sử thay đổi

| Phiên bản | Ngày | Nội dung |
|---|---|---|
| 1.0 | 26/10/2026 | Ban hành lần đầu |
| 1.1 | 27/10/2026 | Kết quả thử nghiệm S1: giới hạn lớp ghi cho T4, phạm vi của `default-runtime` |
| 1.2 | 09/12/2026 | Kết quả thử nghiệm S4: I12 bỏ bước xóa quy tắc tường lửa vì `iptables` không chạy trong gVisor với cấu hình hiện tại |
| 1.3 | 11/12/2026 | Hiện thực gVisor (#13): phiên `mirror` tới máy chủ gói qua bộ chuyển tiếp chạy gVisor riêng của phiên vì gVisor không nhận mạng nối vào sandbox đang chạy; cập nhật T3 và bảng rủi ro còn lại |
| 1.4 | 16/12/2026 | Review toàn bộ M1: T6 bộ công cụ gắn tại `/.crucible-bin`, liên kết cứng, lệnh kiểm tra chạy bằng `eval` và kiểm tra mã băm; T7 script của exec đi qua stdin, tham số của chương trình con vẫn hiện, nêu rủi ro còn lại; I7 bổ sung bước đổi tên thư mục cha |
| 1.5 | 16/12/2026 | T9: đường dẫn tải bản ghi phiên có chữ ký, không ghi `sig` vào log (spec 009) |
| 1.6 | 17/12/2026 | Mục 6.1: bộ kiểm thử cách ly hiện thực tại `services/runtime/internal/isolation` (spec 010), kiểm thêm cấu hình máy phiên, đối chứng dương cho từng loại phép thử; I6 nhận diện gVisor bằng phiên bản nhân; I7 kiểm `CapEff`, công cụ giả ở nhiều thư mục; I12 thêm tuyến mặc định và địa chỉ nguồn giả, không giả địa chỉ `cr-server`; kết quả lần chạy trên `cr-lab` |
