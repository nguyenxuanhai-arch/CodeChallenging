# Đóng góp cho CodeChallenging

## Chuẩn bị công việc

1. Chọn issue trong [Jira CC](https://haixuan.atlassian.net/jira/software/c/projects/CC/boards/34/backlog).
2. Đọc mô tả, tiêu chí nghiệm thu, phụ thuộc và tài liệu Confluence của issue.
3. Giải quyết mơ hồ ảnh hưởng tính đúng trước khi sửa; quyết định còn mở phải có nguồn và tác động.
4. Giữ PR tập trung vào đầu ra của issue và bảo toàn thay đổi không thuộc phạm vi.

Quy trình này áp dụng cho mã, cấu hình và tài liệu. [CC-9](https://haixuan.atlassian.net/browse/CC-9) quản lý việc review/chốt quy ước; đề xuất thay đổi quy ước cũng đi qua PR và Confluence, không tự coi là baseline đã được phê duyệt.

## Nhánh

| Nhánh | Mục đích và đích PR |
| --- | --- |
| `main` | Phiên bản phát hành; nhận PR phát hành từ `develop` |
| `develop` | Nhánh mặc định, nhận PR từ nhánh tác vụ và Dependabot |
| `feature/CC-<số>-<mô-tả>` | Chức năng mới, tách từ `develop` |
| `fix/CC-<số>-<mô-tả>` | Sửa lỗi, tách từ `develop` |
| `docs/CC-<số>-<mô-tả>` | Tài liệu, tách từ `develop` |
| `chore/CC-<số>-<mô-tả>` | Công cụ, CI, cấu hình repository, tách từ `develop` |

Ví dụ: `chore/CC-128-repository-foundation`. Dùng issue key thật, giữ `CC` viết hoa và mô tả ngắn. Nhánh hotfix trực tiếp từ phiên bản phát hành cần được thống nhất riêng, kèm cách đồng bộ lại vào `develop`.

## Cập nhật dependency

Giữ `develop` làm nhánh mặc định để [Dependabot](https://docs.github.com/en/code-security/dependabot/working-with-dependabot/dependabot-options-reference) theo dõi cả bản vá bảo mật và cập nhật định kỳ. Chỉ đưa thay đổi lên `main` qua PR phát hành. Đánh giá lại phạm vi cảnh báo trước khi phát hành bản đầu tiên.

- Đề xuất đang chờ duyệt về Jira. Giữ tên nhánh, commit và tiêu đề do `dependabot[bot]` tạo. Chỉ miễn mã CC cho patch hoặc minor không đổi hành vi, đủ kiểm thử và không liên quan cảnh báo High/Critical. Tạo task khi nâng major, xử lý cảnh báo High/Critical hoặc cần sửa mã, hợp đồng hay dữ liệu.
- Primary kiểm tra nhánh đích và CI rồi dùng **Request review** cho Reviewer được phân công. Khi bot thay đổi HEAD, yêu cầu review lại trên SHA mới. Mở PR hoặc push đơn thuần không kích hoạt Reviewer.
- Reviewer đối chiếu changelog, cảnh báo, lockfile, tương thích runtime và kiểm thử từng thành phần bị ảnh hưởng. Nếu thiếu bằng chứng, yêu cầu bổ sung trước khi duyệt. Primary quyết định squash merge sau khi đủ điều kiện. Không bật auto-merge.

## Commit và Pull Request

Commit chứa mã Jira và hành động rõ ràng, ví dụ:

```text
docs(CC-128): add repository contribution guide
ci(CC-128): add repository quality checks
```

Tiêu đề PR: `[CC-128] Khởi tạo README, quy ước PR và CI nền tảng`.

- Dùng [PR template](.github/PULL_REQUEST_TEMPLATE.md), dẫn URL Jira và Confluence đầy đủ. Đặt mã Jira trong tên nhánh, commit và tiêu đề PR để sẵn sàng cho tích hợp.
- Ghi vấn đề, phạm vi thay đổi, cách kiểm tra và giới hạn còn lại.
- Tạo Draft PR khi chưa sẵn sàng review; chuyển sang Ready for review sau khi tự kiểm tra.
- Không đưa token, mật khẩu, dữ liệu người học hoặc bí mật triển khai vào mã, tài liệu, log và ảnh.
- Không tự thêm người review hoặc quyền sở hữu vào CODEOWNERS khi chưa thống nhất trách nhiệm.

Tên nhánh/commit không tự chứng minh GitHub đã kết nối Jira. Tích hợp và quyền truy cập phải được kiểm tra riêng.

## Review và merge

- Công việc vào `develop`: ưu tiên squash merge, giữ mã CC trong commit tổng hợp.
- Đợt phát hành `develop` vào `main`: dùng merge commit để giữ quan hệ lịch sử; gắn tag theo quyết định phát hành.
- Phản hồi review cần được xử lý và kiểm tra liên quan phải chạy lại sau thay đổi có ảnh hưởng.
- Khi có người review độc lập được phân công, yêu cầu review của người đó. Khi làm một mình, giữ PR, tự kiểm tra và bằng chứng; không cấu hình yêu cầu tự approve.
- Copilot review là nguồn hỗ trợ; việc hoàn tất vẫn đối chiếu tiêu chí nghiệm thu và trách nhiệm review.
- Chỉ bật required checks sau khi tên check đã tồn tại trong run thật; không giả định file workflow đã tự cấu hình ruleset.
- Giữ `main` và `develop`; chỉ dọn nhánh công việc sau merge theo quy tắc bảo vệ nhánh đã thống nhất.

Quyền merge thực tế tuân theo cài đặt repository. PR này không tự thay đổi ruleset, reviewer bắt buộc hoặc cách tính Done trên Jira.

## Kiểm tra trước khi yêu cầu review

```bash
npm ci --prefix .github/tooling --ignore-scripts
npm --prefix .github/tooling run check
git diff --check
```

Công cụ dùng Node.js 24 trở lên. Trên PowerShell có thể gọi `npm.cmd`.

Tooling cố định KaTeX 0.18.2 bằng npm override cho dependency gián tiếp của markdownlint, theo [GHSA-238p-pmpm-9mq7](https://github.com/advisories/GHSA-238p-pmpm-9mq7). Khi nâng linter hoặc gỡ override, kiểm tra lại lockfile, npm audit và Markdown có công thức; thay đổi này chỉ áp dụng công cụ repository.

CI repository kiểm tra định dạng tài liệu, cú pháp YAML workflow, hợp đồng dùng chung, cấu hình Compose và whitespace thay đổi. Khi sửa chức năng, chạy thêm build/test đúng thành phần, ghi rõ dịch vụ và dữ liệu cần thiết. [CC-124](https://haixuan.atlassian.net/browse/CC-124) quản lý mở rộng CI ứng dụng; check repository không thay cho các kiểm thử đó.

Khi thêm hoặc sửa tài liệu khác, bổ sung đường dẫn vào phạm vi lint sau khi xử lý lỗi liên quan. Bản thiết kế frontend tham khảo trong docs/design giữ nội dung gốc và chưa thuộc phạm vi lint; các hướng dẫn còn lại được liệt kê rõ trong script lint:docs.

## Tài liệu và bằng chứng

- Confluence giữ yêu cầu, quyết định và thiết kế; README/CONTRIBUTING giữ lối vào và lệnh làm việc. Dẫn đến nguồn chuẩn thay vì chép tài liệu dài sang nhiều nơi.
- Giữ mã FR-01…FR-12, AI-01…AI-03 và NFR-01…NFR-08 khi công việc có liên quan.
- Nguồn ngoài ghi tác giả/tổ chức, thời gian nếu biết, nơi công bố, URL/quyền sử dụng, nhận xét độ tin cậy, phần đã đối chiếu và giới hạn.
- Ghi riêng kết quả cục bộ và run GitHub Actions với phiên bản/môi trường. Chỉ ghi PASS cho kiểm tra đã chạy; báo cả lỗi, kiểm tra chưa chạy và mục tiêu chưa đạt.
- Cập nhật tài liệu khi hành vi thay đổi. Trạng thái Done cần tiêu chí nghiệm thu và review theo cách làm đã chốt; merge PR không tự hoàn tất mọi điều kiện của issue.

[Quản trị dự án](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6029598) là điểm truy cập các quyết định và đầu ra CC-9. Nguồn hướng dẫn công cụ được ghi tại [README](README.md#nguồn-và-cách-công-bố-kết-quả).

## Tổ chức file

Tuân theo [cấu trúc repository](docs/repository-structure.md). Chỉ commit mẫu .env.example; file env thật, dependency tải về và kết quả build thuộc máy cục bộ. Tài liệu kế hoạch/tracker/review giữ ở Confluence và Jira; repo giữ một hướng dẫn ngắn cho mỗi khu vực.

## Coding Standards

Áp dụng [Coding Standards v1.0](docs/coding-standards.md) và [hướng dẫn theo phạm vi](AGENTS.md) trước khi gửi PR.
