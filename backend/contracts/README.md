# Hợp đồng dùng chung

[CC-55](https://haixuan.atlassian.net/browse/CC-55) tiếp nhận hợp đồng theo [D36 v1.0 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8258262). Bản public 1.3.0 có 14 thao tác Auth, 2 thao tác tra cứu Problem và 4 thao tác Submission. Một số thao tác yêu cầu phiên hoặc quyền tài nguyên, theo khai báo từng thao tác.

[CC-67](https://haixuan.atlassian.net/browse/CC-67) bổ sung [hợp đồng quản trị chấm lại](http/v1/rejudges.openapi.json) tách khỏi API người học. Xem [phạm vi tích hợp Submission](../submission-service/README.md) trước khi nối Problem, Learning và Worker. Public 1.3.0 kế thừa comparison của CC-66 và thêm các thao tác Submission. Catalog và manifest E07 dùng cùng phiên bản, giữ HTTP v1.

- [OpenAPI public](http/v1/public.openapi.json) kế thừa các thao tác từ [D21 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888), do Hải Nguyễn Xuân duyệt và công bố trên Confluence ngày 25/12/2026. Bản trích dùng định dạng OpenAPI `3.1.1`, HTTP major `v1`. [CC-64](https://haixuan.atlassian.net/browse/CC-64) Q1-A bổ sung `ProblemDetail.limits` trong tài liệu `1.1.0`. Service luôn trả hai giới hạn dương. Schema `1.1.0` bắt buộc có `limits`. Kiểm tra hồi quy xác thực fixture `1.0.0` bằng schema gốc, sau đó thêm giới hạn mẫu để đối chiếu các trường còn lại với bản mới. Client kiểm nghiêm theo schema cũ phải cập nhật trước khi dùng response mới vì `additionalProperties` bằng `false`. Dấu kiểm nguồn trong catalog vẫn dành cho bản D21 gốc.
- [Danh mục](catalog.json) ghi phiên bản, dấu kiểm SHA-256 của tệp đính kèm nguồn, phạm vi thao tác, yêu cầu, quyết định và điều kiện tích hợp. Auth sở hữu phiên và `userId`. Problem sở hữu `problemId`, `problemVersionId` và dữ liệu đề. Ranh giới dữ liệu tham chiếu [D20 §4–5](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675).
- [JSON Schema sự kiện v1](events/v1/events.schema.json) chuyển chín loại thông điệp do producer phát từ [D22 v1.0 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903) thành schema kiểm được. Ví dụ v2 của `GradebookPublished` trong D22 dùng để minh họa chuyển phiên bản. Các điều kiện xác nhận bên phát/bên nhận và các luồng HTTP chưa đồng bộ được ghi trong [danh mục](catalog.json) theo [D26 §5.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904).
- G07 áp dụng khi tích hợp Auth/Problem với cơ chế xác minh danh tính và quyền thực tế. [CC-57](https://haixuan.atlassian.net/browse/CC-57) và [CC-64](https://haixuan.atlassian.net/browse/CC-64) triển khai các dịch vụ theo hợp đồng.

## Problem Service · CC-66

[CC-66](https://haixuan.atlassian.net/browse/CC-66) áp dụng [D21 §4.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) và quyết định Q1–Q24. Hai tệp bổ sung là phần trích theo phạm vi CC-66 có mở rộng. Chúng không thay thế tệp D21 v1.0 trên Confluence.

- [Admin 1.2.0](http/v1/admin.openapi.json) giữ tám thao tác gốc. Bổ sung đọc danh sách đề, lịch sử, nội dung, danh sách bộ test, xóa nháp, xác minh, kích hoạt và khôi phục. Lưu cả mảng test theo thứ tự, không trộn thao tác cập nhật từng dòng.
- [Internal 1.3.0](http/v1/internal.openapi.json) gồm đường đọc của Worker, kiểm lease của Submission và yêu cầu xác minh của Judging. Hai đường sau là hợp đồng bên tiêu thụ, cần kiểm với nhà cung cấp thật. `RunnerTestSet` yêu cầu thêm `comparatorConfig`. Worker phải dùng schema tương ứng trước khi tích hợp.
- [Public từ 1.2.0](http/v1/public.openapi.json) thêm `ProblemDetail.comparison` khi có bộ test hiệu lực. Bản cũ chưa có bộ test vẫn đọc được. Consumer dùng schema đóng 1.1.0 cần nâng schema trước khi đọc response mới. HTTP vẫn là v1.

Các bản mở rộng CC-66 chưa phát hành. Trước khi dùng chung, cập nhật Worker để hiểu `comparatorKey`, `versionNo` và `implementationRef`. Judging phải xác nhận `runtimeVersionId` và liên kết lời giải bất biến với ngôn ngữ được phép. Kiểm tra consumer quản trị chấp nhận `CANCELLED`, bắt buộc lý do khi tạo phiên bản kế tiếp và xử lý 409, 412, 413, 428. Không dùng bundle quản trị hoặc nội bộ cho người học.

Bộ kiểm tra repository kiểm riêng từng tệp, ranh giới quyền và fixture. Các điểm tích hợp chưa xác minh được ghi ở [hướng dẫn Problem](../problem-service/README.md).

CC-77 bổ sung `GET /internal/v1/submission/judging-runs/{judgingRunId}/attempts/{attemptId}/execution-config` trong Internal 1.4.0. Worker dùng token `attempt-source:read` và lease hiện hành để đọc cấu hình đã ghim. Claim, kiểm tra lease và API đọc mã giữ schema cũ.

## Classroom · CC-139

[API Classroom 1.0.0](http/v1/classroom.openapi.json) giữ HTTP v1 theo [D21 §3.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888). CC-139 bổ sung danh sách mã mời không chứa mã, tạo và đọc nhóm, cấp trợ giảng lần đầu. [Auth Workload 1.2.0](http/v1/auth-workload.openapi.json) cho Learning xác minh phiên hiện hành và xác nhận tài khoản đích qua scope riêng. [Hướng dẫn Learning](../learning-service/README.md).

## Kiểm tra hợp đồng

Chạy từ thư mục gốc sau khi cài dependency tooling đã khóa.

```bash
npm ci --prefix .github/tooling --ignore-scripts
npm --prefix .github/tooling run check:contracts
```

`check` gọi `check:contracts` trong job `repository-quality`. Redocly CLI kiểm cấu trúc OpenAPI và tham chiếu. Ajv kiểm dữ liệu mẫu theo schema của thao tác và kiểm mẫu manifest. Fixture dùng dữ liệu giả. Quyền tài nguyên, lọc trước phân trang, thu hồi phiên và hành vi Gateway cần kiểm trên dịch vụ ở các issue triển khai.

Khi bổ sung hợp đồng đã được xác nhận, cập nhật [danh mục](catalog.json) cùng tệp OpenAPI và fixture liên quan. Thay đổi hành vi hoặc phạm vi đi qua [D18 Q5-A](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323260) và [sổ quyết định D04](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7176229).

### Nguồn công cụ

- [Redocly CLI](https://github.com/Redocly/redocly-cli), do Redocly duy trì trên GitHub theo giấy phép MIT. [Tài liệu chính thức](https://redocly.com/docs/cli/commands/lint) mô tả lệnh lint; repo dùng công cụ này cho định dạng và tham chiếu của OpenAPI.
- [Ajv](https://github.com/ajv-validator/ajv) và [ajv-formats](https://github.com/ajv-validator/ajv-formats), do dự án Ajv duy trì trên GitHub theo giấy phép MIT. [Tài liệu chính thức](https://ajv.js.org/json-schema.html) mô tả hỗ trợ JSON Schema 2020-12 và kiểm tra định dạng qua plugin. Công cụ kiểm tra cấu trúc dữ liệu theo schema.

## Mẫu đầu vào E07

[Mẫu manifest](e07/manifest.example.json) theo D21 §6 và [schema](e07/manifest.schema.json) dùng để ghi các phiên bản đã khóa. `contract.publicOpenapiFile` và `contract.eventDesignSchemaFile` dẫn đến hiện vật thiết kế tính từ thư mục hợp đồng. Các đường dẫn mẫu cấu hình và lockfile tính từ thư mục gốc repo.

Trước khi chạy, [CC-124](https://haixuan.atlassian.net/browse/CC-124) điền SHA, hợp đồng và schema sự kiện của bản được thử, phiên bản đề/test, runtime, cấu hình mẫu, phụ thuộc và dữ liệu giả rồi kiểm tra với `status: ready`. Giá trị `null` trong mẫu là phần còn chờ khóa. Kết quả hai lần dựng sạch đi vào `evidence` sau khi thực thi. Dùng các `.env.example` PostgreSQL/RabbitMQ trong repo để khai tên biến và thông tin mẫu, giữ giá trị triển khai trong cấu hình cục bộ.

## Submission · CC-67

[Admission 1.1.0](http/v1/admission.openapi.json) giữ trường D21 và bổ sung snapshot Q22. [CC-67](https://haixuan.atlassian.net/browse/CC-67) là bên tiêu thụ, chờ đối chiếu provider Learning. [Rejudge 1.2.0](http/v1/rejudges.openapi.json) dùng rejudge-batches theo D21 với lựa chọn sourceConfigId khi chấm lại toàn phạm vi. [Workload 1.1.0](http/v1/auth-workload.openapi.json) bổ sung các scope Submission và Learning. Cấp token ủy quyền thuộc CC-63.

### [CC-164](https://haixuan.atlassian.net/browse/CC-164) · Metadata cho Submission

[Internal 1.3.0](http/v1/internal.openapi.json) bổ sung POST `/internal/v1/problem/submission-configs/resolve` theo Q19–Q20. Chỉ Submission được cấp `submission:config` tới Problem. PRACTICE kiểm bản công khai đang hoạt động. LAB và REJUDGE chỉ tra bộ test đã xuất bản được ghim theo phiên bản. Submission kiểm permit hoặc quyền quản trị trước khi gọi. Không mở trên Gateway.

`gradingConfigId` là UUID định danh từ chuỗi UTF-8 `grading:` nối với ID bộ test bất biến, dùng chung cho metadata bài giao. CC-67 đối chiếu profile để ghim cấu hình thực thi riêng. API không trả dữ liệu test hoặc thông tin runtime.

## Lab · CC-141 và phần tối thiểu CC-142

[Lab public 1.0.0](http/v1/labs.openapi.json) khai API nháp, giao, đọc, gia hạn và khôi phục quyền theo lớp. [Lab internal 1.0.0](http/v1/lab-internal.openapi.json) tách metadata và quyền đọc bản đã giao của CC-141 với đăng ký PENDING của CC-142. [Admission 1.2.0](http/v1/admission.openapi.json) là provider Learning thật; [Auth Workload 1.4.0](http/v1/auth-workload.openapi.json) chỉ cho phép ba nhánh delegation cụ thể và scope grade-operation:register riêng. Giữ HTTP v1, không mở API nội bộ qua Gateway. [Bằng chứng và tương thích](../../docs/evidence/CC-141/README.md).
