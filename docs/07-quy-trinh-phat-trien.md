# Quy trình phát triển và CI/CD

| Thuộc tính | Giá trị |
|---|---|
| Mã tài liệu | CR-DOC-07 |
| Phiên bản | 1.3 |
| Ngày ban hành | 22/12/2026 |
| Tài liệu liên quan | CR-DOC-03 mục 2 (quản lý hợp đồng), CR-DOC-04 mục 5 (triển khai), `CONTRIBUTING.md`, `.github/` |

## 1. Phạm vi

Tài liệu quy định cấu trúc kho mã, quản lý công việc, quyền sở hữu mã theo module, quy trình pull request, cấu hình bảo vệ nhánh và
pipeline CI. Phần triển khai lên môi trường chuẩn được quy định tại CR-DOC-04 mục 5.

## 2. Kho mã

Toàn bộ hệ thống nằm trong một kho mã `github.com/NhatMinh0311/crucible`.

| Đường dẫn | Nội dung | Chủ sở hữu |
|---|---|---|
| `docs/` | Tài liệu dự án, ADR, tài liệu module, runbook, kết quả thử nghiệm sớm | Trưởng nhóm; `docs/modules/<module>` thuộc chủ module |
| `contracts/` | Hợp đồng giữa các module | Cả ba thành viên |
| `services/runtime/` | M1: `runtime-api` (Go) | Phụ trách M1 |
| `services/content/` | M2: `content-service` (Spring Boot) | Phụ trách M2 |
| `services/learning/` | M3: `learning-service` (Spring Boot) | Phụ trách M3 |
| `web/src/shell/` | Khung giao diện chung | Trưởng nhóm |
| `DESIGN.md` | Ngôn ngữ thiết kế giao diện, khớp token của `web/src/shell/theme` | Trưởng nhóm |
| `web/src/modules/<module>/` | Giao diện của từng module | Chủ module |
| `labs/` | Bài lab mẫu và image bài lab | Phụ trách M2 |
| `infra/`, `deploy/` | Máy ảo, cấu hình Docker Compose, script triển khai | Trưởng nhóm |
| `tests/` | Kiểm thử cách ly, chương trình đo, thí nghiệm sự cố, đầu cuối | Trưởng nhóm |

Nhánh làm việc tạo từ `main`, đặt tên `<loại>/<module>-<mô tả ngắn>`; loại là `feat`, `fix`, `docs`, `test`, `chore`.
Ví dụ: `feat/m2-variant-generator`, `chore/infra-cloud-init`. Pull request được merge bằng squash.

## 3. Quản lý công việc và quy trình pull request

Công việc được quản lý bằng GitHub Issues và Project board `Crucible`:

| Thành phần | Quy ước |
|---|---|
| Issue | Một chức năng hoặc một thử nghiệm sớm; người được giao là chủ module; nội dung ghi mã chức năng, tiêu chí chấp nhận, tài liệu liên quan. Chủ module tự chia issue con khi cần |
| Nhãn | Module `m1`, `m2`, `m3`, `platform`; loại `feature`, `spike`, `infra`, `security`, `test`, `docs`, `content`, `web`, `chore` |
| Milestone | Mốc `MA`–`MD` của lộ trình (CR-DOC-06 mục 4) |
| Board | Cột `Todo`, `In Progress`, `Done`; issue đóng thì tự chuyển sang `Done` |
| Backlog khởi đầu | `.github/backlog.yaml`, tạo trên GitHub bằng `scripts/create-issues.py`; issue phát sinh sau đó tạo trực tiếp trên GitHub |

Issue có đặc tả theo Spec Kit (mục 7) ghi đường dẫn `specs/<số>-<tên>/`.

1. Tạo nhánh, thực hiện thay đổi, mở pull request vào `main` theo mẫu; ghi mã yêu cầu liên quan (`US-C2`, `AC-C2.4`, `BR-M1.3`) và
   issue được giải quyết (`Closes #<số>`) để issue tự đóng khi merge.
2. CI chạy tự động; pull request chỉ merge được khi mọi kiểm tra bắt buộc thành công.
3. Pull request thay đổi đường dẫn có chủ sở hữu được một chủ sở hữu duyệt (mục 4). Mọi trao đổi phải được giải quyết trước khi merge.
4. Commit mới sau khi được duyệt làm mất lượt duyệt cũ.
5. Thay đổi hợp đồng được thực hiện trong pull request riêng, merge trước pull request hiện thực (CR-DOC-03 mục 2.1).

Lệnh và thao tác chi tiết tại `CONTRIBUTING.md`.

## 4. Quyền sở hữu và review

Chủ module chịu trách nhiệm về mã của module mình và tự merge pull request chỉ thay đổi mã đó khi CI thành công. Lượt
duyệt chỉ bắt buộc với đường dẫn có chủ sở hữu trong `.github/CODEOWNERS`; vì GitHub không cho tự duyệt, người duyệt luôn
khác người mở pull request.

| Đường dẫn | Điều kiện merge ngoài CI |
|---|---|
| `services/content/`, `web/src/modules/content/`, `web/src/locales/*/content.json`, `labs/`, `docs/modules/m2-*` | Không cần lượt duyệt; phụ trách M2 tự merge |
| `services/learning/`, `web/src/modules/learning/`, `web/src/locales/*/learning.json`, `docs/modules/m3-*` | Không cần lượt duyệt; phụ trách M3 tự merge |
| `specs/`, `docs/08-nhat-ky-su-dung-ai.md` | Không cần lượt duyệt |
| `services/runtime/`, `web/src/modules/runtime/`, `web/src/locales/*/runtime.json`, `docs/modules/m1-*`, `contracts/runtime-api.yaml`, `images/`, `infra/`, `deploy/`, `tests/`, `.github/` | Trưởng nhóm duyệt; pull request của trưởng nhóm được merge bằng quyền bypass (mục 5) |
| Còn lại (`contracts/`, `web/src/shell/`, thư viện của `web/`, `docs/`) | Một thành viên khác duyệt. Theo quy ước, pull request sửa hợp đồng cần lượt duyệt của chủ mọi module sử dụng hợp đồng đó, ghi trong mô tả pull request |

Pull request thay đổi nhiều nhóm đường dẫn phải thỏa điều kiện của mọi nhóm. Chủ module không sửa mã của module khác.

Cách phân công này cho phép mỗi module tiến triển độc lập. Đổi lại, lỗi mà CI không phát hiện có thể vào `main` mà chưa có
người thứ hai đọc; chủ module yêu cầu review khi thay đổi có rủi ro cao. Môi trường chuẩn không bị ảnh hưởng ngay, vì phiên
bản triển khai được chọn theo tag (CR-DOC-04 mục 5).

## 5. Cấu hình bảo vệ nhánh `main`

Ruleset "main branch protection" áp dụng cho nhánh mặc định, ở trạng thái Active từ ngày 19/10/2026, có cấu hình sau:

| Mục | Giá trị |
|---|---|
| Restrict deletions, Require linear history, Block force pushes | Bật |
| Require a pull request before merging | Bật; số lượt duyệt chung là 0; yêu cầu Code Owners; bỏ lượt duyệt cũ khi có commit mới; yêu cầu giải quyết trao đổi; chỉ squash |
| Require status checks to pass | `contracts`, `runtime`, `content`, `learning`, `web`, nguồn GitHub Actions; nhánh phải cập nhật theo `main` trước khi merge; bổ sung `e2e`, `security` khi mã tương ứng có mặt. Job bị bỏ qua do không đổi đường dẫn của module (điều kiện `if` cấp job) được tính là đạt |
| Bypass list | Repository admin, chế độ For pull requests only: không push trực tiếp; dùng cho pull request của trưởng nhóm ở đường dẫn không có chủ sở hữu khác và khi sự cố cần merge gấp |

Cấu hình được xuất ra `.github/rulesets/main-branch-protection.json` mỗi khi thay đổi, bằng lệnh
`gh api repos/NhatMinh0311/Crucible/rulesets/<id>` rồi bỏ các trường do máy chủ sinh (`id`, `source`, `node_id`,
`created_at`, `updated_at`, `_links`, `current_user_can_bypass`). Tệp dùng được với chức năng Import a ruleset.

## 6. Pipeline CI

Workflow `.github/workflows/ci.yml` chạy khi có pull request vào `main` và khi có commit trên `main`. Job của module chỉ
chạy khi pull request thay đổi đường dẫn của module hoặc `contracts/`.

| Job | Nội dung | Trạng thái |
|---|---|---|
| `changes` | Xác định đường dẫn thay đổi để chỉ chạy job liên quan | Đang chạy |
| `contracts` | Lint OpenAPI (`redocly lint`), kiểm tra AsyncAPI (`asyncapi validate`), kiểm tra lược đồ và quy tắc ngữ nghĩa của đặc tả bài lab trong `contracts/lab-spec/examples/` và `labs/` | Đang chạy |
| `dev-env` | Khởi động dịch vụ phụ thuộc của `dev/compose.yaml`, chạy `dev/check.sh` | Đang chạy |
| `runtime` | Mã sinh khớp hợp đồng, `gofmt`, `go vet`, `staticcheck`; build image bộ công cụ và image nền bài lab; `go test -race` gồm kiểm thử tích hợp với PostgreSQL, RabbitMQ (Testcontainers) và Docker Engine của runner | Đang chạy |
| `content`, `learning` | Gradle build: sinh mã từ hợp đồng, biên dịch, kiểm thử đơn vị và tích hợp với Testcontainers | Đang chạy |
| `web` | Sinh kiểu từ hợp đồng, kiểm tra kiểu, lint (oxlint), kiểm thử (Vitest), build | Đang chạy |
| `e2e` | Dựng toàn bộ dịch vụ bằng Docker Compose trên runner, chạy luồng đầu cuối bằng Playwright | Bổ sung từ mốc MA |
| `security` | gitleaks, Trivy cho phụ thuộc và tệp Compose | Bổ sung khi có mã |
| `images` | Chỉ trên `main`: build image, Trivy, đẩy lên GHCR với tag `main-<sha>` | Bổ sung từ mốc MB |
| `upgrade` | Chạy bản phát hành trước bằng Docker Compose, tạo dữ liệu, nâng cấp lên mã hiện tại, kiểm tra (Q14) | Bổ sung sau `v0.1.0` |

Workflow `.github/workflows/release.yml` chạy khi có tag `vX.Y.Z`: build image với tag phiên bản, đẩy lên GHCR, đóng gói
`deploy/` và tạo GitHub Release với ghi chú phát hành (CR-DOC-04 mục 6).

Workflow chỉ có quyền đọc nội dung kho mã, trừ job `images` có thêm quyền ghi package.

## 7. Phát triển với trợ lý AI

Các thành viên dùng trợ lý AI để viết mã; quy trình dưới đây bảo đảm thành viên duyệt giải pháp trước khi mã được viết
và mã do AI viết tuân theo cùng một chuẩn.

| Thành phần | Nội dung |
|---|---|
| `AGENTS.md` | Quy tắc bắt buộc cho mọi trợ lý AI: phạm vi sửa mã, không tự quyết định nghiệp vụ, kiểm thử mang mã tiêu chí, quy ước mã nguồn. `CLAUDE.md` nạp lại nội dung này cho Claude Code |
| GitHub Spec Kit | Mỗi tính năng có `specs/<số>-<tên>/spec.md`, `plan.md`, `tasks.md`. Pull request đặc tả và kế hoạch được duyệt trước; pull request hiện thực dẫn tới thư mục `specs/` tương ứng. Spec Kit cố định ở phiên bản 1.2.3; mỗi thành viên tự khởi tạo cho trợ lý AI của mình (CONTRIBUTING mục 1.6). Kho mã chỉ chứa hiến pháp (`.specify/memory/constitution.md`) và mẫu tiếng Việt (`.specify/templates/overrides/`) |
| Skill `frontend-design` (Anthropic) | Dùng khi tạo màn hình mới để có định hướng thẩm mỹ thống nhất; kết hợp shadcn/ui và theme chung |
| Review | Pull request do AI viết được người review theo CODEOWNERS đọc như mã do người viết; người mở pull request chịu trách nhiệm về nội dung |

Luồng một tính năng:

```mermaid
flowchart LR
    ac[Tiêu chí chấp nhận<br/>CR-DOC-01] --> spec[spec.md<br/>làm rõ trường hợp biên]
    spec --> plan[plan.md]
    plan --> pr1[PR đặc tả và kế hoạch<br/>được duyệt]
    pr1 --> tasks[tasks.md]
    tasks --> code[AI viết mã và kiểm thử<br/>theo từng việc]
    code --> pr2[PR hiện thực<br/>CI, review]
```

## 8. Truy vết

| Đối tượng | Truy vết qua |
|---|---|
| Thay đổi mã nguồn | Commit trên `main`, mỗi commit tương ứng một pull request |
| Lý do thay đổi | Issue, mô tả pull request, mã yêu cầu và mã quy tắc |
| Tiến độ | Project board và milestone `MA`–`MD` |
| Người duyệt | Lịch sử review |
| Kết quả kiểm thử | Lịch sử chạy GitHub Actions |
| Phiên bản đang chạy trên môi trường chuẩn | Nhật ký triển khai `/opt/crucible/deploy.log` trên `cr-server` |
| Cấu hình ngoài kho mã | Ruleset (tệp xuất), tài khoản collaborator, cấu hình Tailscale, ghi tại tài liệu này và CR-DOC-04 |

## Lịch sử thay đổi

| Phiên bản | Ngày | Nội dung |
|---|---|---|
| 1.0 | 26/10/2026 | Ban hành lần đầu |
| 1.1 | 26/10/2026 | Spec Kit 1.2.3: thành viên tự khởi tạo; hiến pháp và mẫu tiếng Việt dùng chung |
| 1.2 | 14/12/2026 | Mục 4: mã M1 và phần chung có thêm phụ trách M3 làm người review chéo |
