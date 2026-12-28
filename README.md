# CodeChallenging

CodeChallenging là nền tảng web tiếng Việt phục vụ tự học và giảng dạy lập trình. Sinh viên viết mã, nộp bài, nhận phản hồi rồi thử sức với một bài tương đương khi tắt trợ giảng. Giảng viên giao bài theo lớp, kiểm soát mức hỗ trợ và đối soát kết quả trước khi công bố điểm.

## Phạm vi MVP 1.0

[Đề cương V6](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) được duyệt ngày 23/12/2026. Hải Nguyễn Xuân đã duyệt baseline phạm vi G0 tại [D11 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897407) ngày 23/12/2026 ([CC-17](https://haixuan.atlassian.net/browse/CC-17)). Bảng dưới mô tả mục tiêu của MVP. Cấu trúc mã hiện có được ghi riêng ở phần repository. Bằng chứng triển khai và kiểm thử được quản lý theo từng issue.

| Nhóm | Phạm vi dự kiến |
| --- | --- |
| Tài khoản | Email, Google và GitHub. Khách, người học, giảng viên, trợ giảng và quản trị viên có quyền theo tài nguyên và lớp. |
| Luyện tập | Bài có phiên bản, lộ trình, nháp cá nhân, chạy thử và chấm bất đồng bộ cho C, C++, Java, Python. |
| Lớp học | Thành viên, bài giao, hạn nộp, chính sách trợ giúp, duyệt và xuất điểm. Đối soát theo biên nhận và lần chấm. |
| Trợ giảng | AI-01 giải thích lỗi, AI-02 gợi ý ba mức, AI-03 hỏi đáp có nguồn, AI-04 nhận xét chất lượng mã. |
| Tiến độ | Thống kê cá nhân và lớp, thảo luận có kiểm duyệt, thông báo theo lựa chọn. |

Trong MVP 1.0, giảng viên chọn `ALL_OR_NOTHING`, `PARTIAL` hoặc `SUBTASK` cho từng bài trong Lab. Mỗi bài lấy điểm cao nhất đúng hạn, hòa điểm lấy lượt sớm nhất. Điểm thành phần không đồng nghĩa với Solved. Bài nộp lớp không ảnh hưởng thứ hạng công khai. Xem [D08 §5](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897309).

Bộ chấm quyết định kết quả thực thi. AI không thay điểm hoặc truy cập test ẩn. Khi AI gián đoạn, luồng nộp và chấm vẫn phải hoạt động. Máy chủ xác minh quyền theo lớp kể cả khi người dùng đã mở phiên làm việc từ trước.

Môi trường tái lập và thử nghiệm trực tuyến theo lời mời là hai đầu ra riêng. Mục tiêu 50 bài và 200 tình huống AI chia đều bốn chế độ dùng để lập kế hoạch. Việc dùng dữ liệu thật và ngân sách phải được duyệt riêng. Thi đấu, chấm từng phần trong thi đấu và bộ so sánh tùy chỉnh thuộc lộ trình 1.1, đa tổ chức và kết nối LMS thuộc 2.0.

## Tài liệu và công việc

| Nguồn | Vai trò |
| --- | --- |
| [Đề cương V6](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) | Mục tiêu, phạm vi và yêu cầu FR/AI/NFR |
| [CC-22](https://haixuan.atlassian.net/browse/CC-22) · [D16 v1.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290309) | 21 màn hình, 25 use case, prototype HTML và 69 dòng truy vết. Q1-A đến Q7-A đã duyệt ở bước đặc tả. Theo [D34 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8258200), giao diện prototype chỉ minh họa nghiệp vụ và không được chọn để triển khai. |
| [CC-21](https://haixuan.atlassian.net/browse/CC-21) · [D15 v1.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257556) | Quy tắc nghiệp vụ, từ điển, ma trận quyền và nghiệm thu. Xem Q1-A đến Q3-A trước khi triển khai FR-07, FR-14, FR-15 và FR-19. |
| [CC-20](https://haixuan.atlassian.net/browse/CC-20) · [D14 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323074) | NFR-01–08, cấu hình pilot và cách đo. Q1-A đến Q6-A là mục tiêu thử, chưa có kết quả đo. |
| [CC-19](https://haixuan.atlassian.net/browse/CC-19) · [D13 v1.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093974) | SRS của FR-01–20 và AI-01–04. Xem §4 để đối chiếu mã trước V5. |
| [CC-18](https://haixuan.atlassian.net/browse/CC-18) · [D12 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093924) | Hành trình, quyền theo lớp và truy vết FR-01–20. Xem [hướng dẫn đối chiếu](docs/README.md) cho Q1-A đến Q4-A. |
| [CC-16](https://haixuan.atlassian.net/browse/CC-16) · [D10 v0.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668085) | Dữ liệu, quyền sử dụng và hạn mức AI theo từng bài lập trình. Trần chi mới 0 đồng. |
| [CC-15](https://haixuan.atlassian.net/browse/CC-15) · [D09 v0.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7995414) | Bốn chức năng AI, ba mẫu quyền theo bài giao và giới hạn gợi ý, dữ liệu, bằng chứng |
| [CC-14](https://haixuan.atlassian.net/browse/CC-14) và [sổ quyết định](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7176229) | Phạm vi Lab, QĐ-07, TĐ-05 và lịch sử thay đổi |
| [Trang chủ Confluence CC](https://haixuan.atlassian.net/wiki/spaces/CC/overview) | Điểm truy cập bộ hồ sơ |
| [Quản trị dự án](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6029598) | Quy ước, quyết định và review |
| [Kiến trúc và nền tảng](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6094913) | Thiết kế, hợp đồng và dữ liệu |
| [Chất lượng và bàn giao](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6127643) | Kế hoạch kiểm chứng và bằng chứng |
| [Mục lục backlog](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6127698) | Truy vết yêu cầu và issue |
| [Jira CC](https://haixuan.atlassian.net/jira/software/c/projects/CC/boards/34/backlog) | Công việc, phụ thuộc và nghiệm thu |

Confluence là nguồn yêu cầu và quyết định; Jira là nguồn trạng thái công việc; GitHub lưu mã, PR và kết quả kiểm tra theo phiên bản. Cấu trúc và hướng dẫn thao tác trong repo nằm tại [docs](docs/README.md); kế hoạch và tracker dùng nguồn chuẩn ở trên.

## Cấu trúc repository

```text
backend/
  api-gateway/
  discovery-server/
  auth-service/
  user-service/
  problem-service/
  submission-service/
  judging-service/
frontend/
tools/java-quality/
scripts/check-quality.py
infrastructure/
  docker/postgres/
  docker/rabbitmq/
  database/
docs/
  design/
.github/
  PULL_REQUEST_TEMPLATE.md
  workflows/repository-checks.yml
  workflows/coding-standards.yml
  tooling/
CONTRIBUTING.md
```

Xem [quy tắc cấu trúc](docs/repository-structure.md) và [hạ tầng cục bộ](infrastructure/README.md). Tham khảo [tài liệu backend](backend/README.md), [cấu hình frontend](frontend/package.json) và [tài liệu frontend](frontend/README.md) khi làm việc với từng thành phần. Yêu cầu runtime lấy từ cấu hình của thành phần liên quan; không dùng phiên bản Node của công cụ tài liệu làm phiên bản frontend mặc định.

## Bắt đầu đóng góp

Đọc [CONTRIBUTING.md](CONTRIBUTING.md), chọn issue Jira và đối chiếu tài liệu liên quan trước khi sửa.

```bash
git switch develop
git pull --ff-only origin develop
git switch -c docs/CC-7-project-charter
```

Các nhánh công việc mở PR vào `develop`; đợt phát hành mở PR từ `develop` vào `main`. Nội dung PR dùng [mẫu chung](.github/PULL_REQUEST_TEMPLATE.md) để dẫn issue, tài liệu và bằng chứng kiểm tra.

## Kiểm tra repository

Cần Node.js 24 trở lên và npm để chạy các công cụ tài liệu:

```bash
npm ci --prefix .github/tooling --ignore-scripts
npm --prefix .github/tooling run check
git diff --check
```

Trên PowerShell, có thể dùng `npm.cmd` thay cho `npm` nếu execution policy chặn `npm.ps1`.

Workflow **Repository checks** chỉ chạy theo sự kiện `push` khi đẩy thay đổi lên `main` hoặc `develop`. Push lên nhánh công việc hoặc đẩy tag không tạo lượt chạy `push`. Khi mở hoặc cập nhật PR vào `main` hoặc `develop`, workflow vẫn chạy qua `pull_request`. Bạn cũng có thể chạy thủ công qua `workflow_dispatch`.

Check **repository-quality** lint tài liệu, phân tích cú pháp YAML workflow, kiểm tra [hợp đồng dùng chung](backend/contracts/README.md), xác thực cấu hình Compose và kiểm tra whitespace của thay đổi Git. Không dùng path filter để bỏ qua PR chỉ đổi tài liệu.

Whitespace được kiểm tra trên thay đổi ròng: PR dùng merge-base với nhánh đích; push có SHA trước đó dùng toàn bộ khoảng before→HEAD. Khi tạo mới `main` hoặc `develop` hay chạy thủ công, workflow dùng merge-base với origin/develop, rồi origin/main (bỏ qua chính nhánh đang kiểm tra). Chỉ dùng empty tree khi chưa có cả hai ref nền; không thu hẹp về commit cuối nếu base được cung cấp bị lỗi. Các ca hồi quy của quy tắc này chạy trong npm run check.

Workflow [Coding standards examples](.github/workflows/coding-standards.yml) kiểm tra [công cụ Java](tools/java-quality/), React và chạy thử Auth khi tệp mẫu hoặc cấu hình liên quan thay đổi. Xem [lệnh kiểm tra](docs/coding-standards.md).

Riêng repository-quality không build/test ứng dụng hay triển khai môi trường. Kết quả xanh của check này chỉ phản ánh phạm vi kiểm tra repository. [CC-124](https://haixuan.atlassian.net/browse/CC-124) mở rộng CI ứng dụng sau nền tảng backend/frontend; [CC-36](https://haixuan.atlassian.net/browse/CC-36) quản lý thiết kế CI/môi trường. Hướng dẫn chạy hệ thống được kiểm chứng theo CC-56, CC-58 và CC-124.

### CI ứng dụng và bằng chứng tái lập

[D30 §4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7669057) hướng dẫn [CC-124](https://haixuan.atlassian.net/browse/CC-124) cho NFR-07. Xem [workflow](.github/workflows/repository-checks.yml), [quy tắc chọn job](.github/tooling/ci.mjs) và [ma trận D17](docs/requirements/CC-23_D17_Matrix_1.1.csv).

PR dùng merge-base và HEAD của PR để chọn phạm vi. GitHub chạy kiểm thử trên bản ghép thử. Push dùng hai đầu của lần push. Lượt thủ công, thiếu mốc và đường dẫn chưa phân loại chọn toàn bộ. Xem kế hoạch trong `detect-changes`, kết quả trong `ci-summary` của PR hoặc `ci-report` của push và chạy thủ công. GitGuardian độc lập với workflow.

Từ thư mục gốc sau khi cài tooling, dùng Node 24.14.0 và npm 11.9.0 cho frontend. Các lệnh sau dùng Bash và checkout đủ lịch sử.

```bash
node --test .github/tooling/ci.test.mjs .github/tooling/e07.test.mjs
CONTRACT_BASE=$(git merge-base origin/develop HEAD) npm --prefix .github/tooling run check:contracts
npm ci --prefix frontend --ignore-scripts
npm --prefix frontend test -- --watchAll=false --runInBand
npm --prefix frontend run build
python3 scripts/check-quality.py both --base origin/develop
python3 docs/requirements/check_d18.py
node docs/design/regression.cjs
```

Trong từng module backend dùng Temurin 21.0.13.1+2, Maven Wrapper 3.9.11 và `sh ./mvnw -B -ntp -DfailIfNoTests=true clean verify`. Xem [cấu hình backend](backend/README.md). Mỗi job có PostgreSQL 16.16 riêng với `SPRING_DATASOURCE_URL`, `DB_USERNAME`, `DB_PASSWORD` tạm. Auth cần DB trống tên `auth_test`. Chỉ bật Eureka client cho Discovery trong các ca này.

Job [migration](.github/tooling/migration.sh) dùng Flyway của từng service để cài mới và nâng cấp Auth, User trên PostgreSQL tạm. Nhánh nâng cấp lấy SQL từ `MIGRATION_BASE` do `detect-changes` xác định (merge-base của PR hoặc commit trước push). Khi thiếu mốc, dùng bản [38ad7ce](https://github.com/nguyenxuanhai-arch/CodeChallenging/commit/38ad7ce36d08a55c252066c37dd2567681448ee1). Job thêm dữ liệu giả trước khi chạy migration hiện tại và kiểm lại sau nâng cấp, sao lưu và phục hồi. Trên bản phục hồi, sửa V1 phải gây lỗi checksum, thêm migration thử hợp lệ phải tạo được bảng và giữ dữ liệu. Hai ca thử này không thay đổi SQL của ứng dụng.

Với lần phát hành đầu, CI kiểm tra cây Git tại mốc so sánh. Nếu chưa có `backend/contracts`, job vẫn kiểm tra toàn bộ hợp đồng hiện tại và ghi rõ chưa có phiên bản cũ để đối chiếu. Với từng service chưa có thư mục Flyway, job cài mới, thêm dữ liệu giả và chạy lại Flyway trên cùng DB, sau đó vẫn kiểm tra phục hồi, checksum và migration bổ sung. Kết quả này không tính là nâng cấp. Mốc Git không hợp lệ, thiếu fixture trong bộ hợp đồng đã có hoặc thiếu V1 trong thư mục migration đã có đều làm job thất bại.

[Hồi quy baseline](.github/tooling/test-baselines.sh) dùng lịch sử Git đầy đủ. Chạy `bash .github/tooling/test-baselines.sh contracts` sau khi cài tooling. Job migration kiểm tra thêm mốc đối chứng trên PostgreSQL tạm khi đổi script hoặc workflow. Không chạy trên DB đang sử dụng.

Job hạ tầng kiểm tra [Compose platform](infrastructure/docker/platform/compose.yml) trên runner riêng. Kiểm tra khởi động service chưa chứng minh nghiệp vụ Judge. Khi thêm module AI hoặc migration của service mới, bổ sung runner và fixture tương ứng trước khi tích hợp.

Các artifact `tests-*` chỉ chứa tên service, SHA thử và số ca. Thiếu kết quả của một service đã chọn sẽ làm tổng hợp bị lỗi. Artifact `e07-inputs-*` lưu thông tin đầu vào trong 7 ngày. Dùng `node .github/tooling/e07.mjs` để xem manifest tạm của checkout sạch. Digest POM và Wrapper chỉ định danh đầu vào build.

Đối soát hai lần dựng sạch bằng `node .github/tooling/e07.mjs A.json B.json` trong thư mục gốc. Mỗi hồ sơ có `environment` riêng, cùng [manifest](backend/contracts/e07/manifest.schema.json) ở trạng thái `ready`, `results` cho T1–T6 gồm `receipt`, `score`, `verdict` và đánh giá AI `rubric`, `permissions`, `variation` trong `ai`. Lưu hai log, manifest và `diff-report.json` cho CC-126. Thiếu phiên bản test hoặc lệch điểm phải dừng xác nhận. Ca giả trong [test E07](.github/tooling/e07.test.mjs) chỉ kiểm bộ đối soát. Chưa xác nhận tái lập MVP khi thiếu runtime Judge, dữ liệu hoặc đánh giá AI thực tế.

CI lưu cache Maven Wrapper và dependency theo module, job và cấu hình Maven. Khi Wrapper báo lỗi tải bản phân phối, bước chuẩn bị thử tối đa ba lần, chờ 5 rồi 10 giây. Lỗi checksum, build và test dừng ngay. Kiểm tra bằng `bash .github/tooling/test-maven-bootstrap.sh` trên Linux.

OpenAPI, AsyncAPI và schema JSON/YAML mới phải có kiểm tra tương ứng trong [bộ kiểm tra hợp đồng](.github/tooling/check-contracts.test.mjs). CI nhận diện theo đường dẫn và các khóa cấp gốc `openapi`, `asyncapi`, `swagger`, `$schema` kể cả khi tên tệp không mô tả hợp đồng. E07 từ chối định danh chỉ chứa khoảng trắng.

## Nguồn và cách công bố kết quả

Bộ yêu cầu nội bộ nằm trên Confluence CC, do chủ đề tài định hướng; phiên bản được duyệt và bằng chứng review ghi trên tài liệu tương ứng. Mỗi PR nêu lệnh đã chạy, kết quả và giới hạn; việc có mã nguồn hoặc pipeline không thay cho nghiệm thu.

Hướng dẫn công cụ được đối chiếu ngày 17/12/2026 với các nguồn sơ cấp:

| Nguồn | Đơn vị/tác giả và mức sử dụng |
| --- | --- |
| [GitHub Actions](https://docs.github.com/en/actions/get-started/quickstart) | GitHub; tài liệu chính thức về workflow, không chứng nhận CI của repo đã chạy |
| [Liên kết GitHub với Jira](https://support.atlassian.com/jira-cloud-administration/docs/use-the-github-for-jira-app/) | Atlassian; tài liệu chính thức về mã issue và dữ liệu phát triển |
| [markdownlint-cli2](https://github.com/DavidAnson/markdownlint-cli2) | David Anson; README của chính công cụ, dùng đối chiếu cấu hình và lệnh lint |
| [yaml](https://github.com/eemeli/yaml) | Eemeli Aro và cộng tác viên; tài liệu thư viện dùng phân tích YAML |

Nguồn trên là tài liệu công cụ trực tuyến; không tự gán ngày xuất bản riêng khi nguồn không nêu. Phân tích YAML chỉ kiểm tra cú pháp, không xác minh toàn bộ ngữ nghĩa GitHub Actions, quyền truy cập link riêng tư hoặc tính đúng của sản phẩm.
