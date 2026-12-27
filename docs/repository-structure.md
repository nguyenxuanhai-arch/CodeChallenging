# Cấu trúc repository

## Phân chia trách nhiệm

```text
.github/                  PR template, workflow và công cụ CI repository
tools/java-quality/       Cấu hình Maven, Checkstyle và mẫu Java cho Spotless
scripts/check-quality.py  Kiểm tra mẫu hoặc tệp thay đổi từ gốc repo
backend/                  Các module Maven độc lập và hợp đồng dùng chung
  contracts/              Hợp đồng API, fixture và đầu vào E07
  <service>/
    .mvn/                 Maven Wrapper
    src/main/java/        Mã ứng dụng
    src/main/resources/   Cấu hình và hợp đồng đi kèm mã
    src/test/java/        Kiểm thử service
frontend/
  public/                 Tài nguyên tĩnh được ứng dụng sử dụng
  src/components/         Thành phần giao diện
  src/layouts/            Layout
  src/pages/              Trang
infrastructure/
  docker/postgres/        Compose và mẫu env PostgreSQL/pgAdmin
  docker/rabbitmq/        Compose và mẫu env RabbitMQ
  database/               SQL tham khảo cần review
docs/
  design/                 Thiết kế nguồn tham khảo
README.md                 Điểm vào dự án
CONTRIBUTING.md            Quy ước cộng tác và kiểm chứng
```

Giữ nguyên tên module, package Java và vị trí tài nguyên đang được ứng dụng dùng. Thư mục mới chỉ tạo khi có đầu ra thật; không tạo cây rỗng hoặc nhiều lớp wrapper cho cùng một mục đích.

## Quy tắc file

- Mỗi khu vực có một README ngắn dẫn tới nguồn chuẩn; tránh lặp API/test/runbook giữa nhiều file.
- Kế hoạch và task ở Jira/Confluence. Tài liệu sinh mã, checklist tổ chức file một lần, thông báo hoàn thành và template chung đã lỗi thời được bỏ khỏi cây mã; lịch sử Git vẫn giữ bản trước.
- `.env`, log, node_modules, target, build và coverage là dữ liệu cục bộ. Chỉ commit `.env.example` có tên biến và giá trị mẫu không chứa bí mật thật.
- Giữ Maven Wrapper, package-lock, cấu hình build, OpenAPI và kiểm thử có mục đích. Không phân loại chúng là rác theo phần mở rộng.
- Giữ asset đang được HTML, manifest hoặc mã nguồn tham chiếu. Xóa asset không còn tham chiếu sau khi kiểm tra.
- `database/reference-schema.sql` là bản đối chiếu cũ; migration chính thức cần được thiết kế theo ownership và phiên bản dữ liệu, không tự động chạy file này.

## Tài liệu có thẩm quyền

[Đề cương](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009), [quản trị dự án](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6029598) và [kiến trúc](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6094913) là nguồn nội bộ của đề tài. Cây mã là nguồn kiểm tra đường dẫn/cấu hình; chỉ kết luận runtime sau khi thực thi và lưu bằng chứng.

Bản thiết kế frontend được giữ làm đầu vào tham khảo, chưa tự xác nhận tác giả/ngày công bố riêng hoặc phê duyệt baseline. Review/thay đổi nguồn thiết kế tuân theo Jira và Confluence.
