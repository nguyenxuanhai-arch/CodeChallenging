# Backend CodeChallenging

Các dịch vụ Spring Boot/Maven độc lập; mã nguồn đặt tại `src/main/java`, cấu hình tại `src/main/resources`, kiểm thử tại `src/test/java`. POM hiện khai báo Java 21.

| Thư mục | Vai trò | Cổng trong cấu hình |
| --- | --- | --- |
| [api-gateway](api-gateway/) | Gateway | 8080 |
| [auth-service](auth-service/) | Tài khoản và token | 8081 |
| [user-service](user-service/) | Hồ sơ | 8082 |
| [problem-service](problem-service/) | Bài tập và test case | 8083 |
| [submission-service](submission-service/) | Bài nộp | 8084 |
| [judging-service](judging-service/) | Bộ chấm | 8085 |
| [discovery-server](discovery-server/) | Eureka | 8761 |

Tên và cổng được đối chiếu với cấu hình trong repo; bảng không chứng nhận chức năng đã nghiệm thu.

## Cấu hình và công cụ

- Dùng Maven Wrapper có sẵn trong từng service: `./mvnw` trên Linux/macOS, `mvnw.cmd` trên Windows.
- Chạy riêng từng service từ IDE với file `.env.local` trong thư mục service. Sau bước setup của platform, chạy `python platform_stack.py init-service-env` tại `infrastructure/docker/platform` để tạo các file còn thiếu. Nạp file của từng module trong cấu hình chạy và dùng profile `local`. Ví dụ Auth kết nối PostgreSQL tại `127.0.0.1:15432` theo cấu hình Docker mặc định.
- Để theo dõi bảy ứng dụng HTTP bằng Grafana, dùng profile Spring `local,observe` và profile Docker Compose `monitoring` theo [hướng dẫn giám sát](../infrastructure/docker/observability/README.md).
- [Hạ tầng Docker](../infrastructure/docker/platform/README.md) gồm PostgreSQL, RabbitMQ và Mailpit. Stack tích hợp dùng file .env riêng đặt cạnh Compose.
- Auth, User, Problem và Submission dùng DB riêng. Judging nhận việc từ broker, không có datasource. Learning và AI Tutor mới có DB dự phòng. Auth dùng Flyway trên schema auth_v1. Chỉ dùng dữ liệu giả.
- [SQL tham khảo](../infrastructure/database/reference-schema.sql) là lược đồ cũ giữ để đối chiếu, không phải migration và không được Compose tự nạp.

## Hợp đồng và kiểm chứng

[Bộ hợp đồng dùng chung](contracts/README.md) dẫn tới OpenAPI D21 cho Auth và Problem dành cho client. Xem [Auth v1](auth-service/README.md). Problem giữ khung dịch vụ CC-56. User bổ sung tạo và đọc hồ sơ chính chủ trong [cấu hình tích hợp danh tính](user-service/README.md). Các API hồ sơ, bài tập và test case cũ đã được gỡ. Đối chiếu bộ D21 với controller, Gateway và quyền thực tế khi triển khai các luồng liên quan.

Profile local kiểm tra routing qua Eureka bằng health của Problem. Gateway chuyển các đường dẫn Auth v1 tới Auth qua Eureka. Cấu hình identity chạy riêng qua HTTPS. Việc mở cho môi trường dùng chung chờ G07 trong [catalog](contracts/catalog.json). CC-124 phụ trách CI ứng dụng và E07.
