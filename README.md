# CodeChallenging

Nền tảng luyện tập lập trình trực tuyến tích hợp hệ thống chấm bài tự động và trợ giảng AI theo kiến trúc Microservices.

## Mục tiêu và phạm vi đề tài

CodeChallenging được xây dựng từ bộ yêu cầu của đề tài, với hành trình chọn bài, viết mã, chạy thử, nộp bài, nhận kết quả và tiếp tục luyện tập. Phạm vi gồm:

- Tài khoản, phân quyền người học/quản trị, hồ sơ và theo dõi tiến trình.
- Ngân hàng bài tập, phiên bản đề/test, không gian soạn mã và lịch sử bài nộp.
- Chấm bài bất đồng bộ cho C++, Java và Python; giới hạn tài nguyên và khôi phục tác vụ.
- AI giải thích lỗi dựa trên bằng chứng, gợi ý từng bước theo mức hỗ trợ và hỏi đáp kiến thức có nguồn.
- Quản trị nội dung, bộ chấm và trợ giảng; kiểm chứng chất lượng, bảo mật và khả năng tái lập.

Phạm vi chi tiết, ngoài phạm vi và tiêu chí nghiệm thu được quản lý trong đề cương Confluence. Hướng dẫn AI không quyết định verdict hoặc điểm của bộ chấm.

## Tài liệu và công việc

| Nguồn | Vai trò |
| --- | --- |
| [Đề cương đề tài](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) | Mục tiêu, phạm vi và yêu cầu FR/AI/NFR |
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
infrastructure/
  docker/postgres/
  docker/rabbitmq/
  database/
docs/
  design/
.github/
  PULL_REQUEST_TEMPLATE.md
  workflows/repository-checks.yml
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

Workflow **Repository checks**, check **repository-quality**, chạy khi push, khi mở/cập nhật PR vào `main` hoặc `develop`, và qua `workflow_dispatch`. Nó lint tài liệu hướng dẫn repository/backend/frontend/hạ tầng, phân tích cú pháp YAML workflow, xác thực cấu hình Compose và kiểm tra whitespace của thay đổi Git. Không dùng path filter để bỏ qua PR chỉ đổi tài liệu.

Whitespace được kiểm tra trên thay đổi ròng: PR dùng merge-base với nhánh đích; push có SHA trước đó dùng toàn bộ khoảng before→HEAD. Push nhánh mới hoặc chạy thủ công dùng merge-base với origin/develop, rồi origin/main (bỏ qua chính nhánh đang kiểm tra). Chỉ dùng empty tree khi chưa có cả hai ref nền; không thu hẹp về commit cuối nếu base được cung cấp bị lỗi. Các ca hồi quy của quy tắc này chạy trong npm run check.

CI này chưa build/test backend hoặc frontend và không triển khai môi trường. Kết quả xanh của check này chỉ phản ánh phạm vi kiểm tra repository. [CC-124](https://haixuan.atlassian.net/browse/CC-124) mở rộng CI ứng dụng sau nền tảng backend/frontend; [CC-36](https://haixuan.atlassian.net/browse/CC-36) quản lý thiết kế CI/môi trường. Hướng dẫn chạy hệ thống được kiểm chứng theo CC-56, CC-58 và CC-124.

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
