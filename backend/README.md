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
- PostgreSQL/RabbitMQ cục bộ nằm trong [infrastructure](../infrastructure/README.md).
- Cấu hình Spring nằm trong từng service; `.env` của Docker Compose không tự nạp vào Spring. Đối chiếu datasource và truyền biến môi trường tương ứng như `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` khi chạy.
- Các service dùng các database riêng trong cấu hình; Compose PostgreSQL chỉ khởi tạo một database ban đầu. Chưa có script provision toàn bộ database/service trong phạm vi dọn cấu trúc này.
- [SQL tham khảo](../infrastructure/database/reference-schema.sql) là lược đồ cũ giữ để đối chiếu, không phải migration và không được Compose tự nạp.

## Hợp đồng và kiểm chứng

[Bộ hợp đồng dùng chung](contracts/README.md) dẫn tới OpenAPI D21 cho Auth và Problem dành cho client. Các YAML [Auth](auth-service/src/main/resources/openapi-auth-service.yaml) và [User](user-service/src/main/resources/openapi-user-service.yaml) đi kèm bộ khung hiện tại. Đối chiếu bộ D21 với controller, Gateway và quyền thực tế khi triển khai các luồng liên quan.

Kế hoạch, yêu cầu và bằng chứng nghiệm thu nằm trong [Confluence CC](https://haixuan.atlassian.net/wiki/spaces/CC/overview). Build/test ứng dụng và hướng dẫn khởi chạy tái lập được hoàn thiện theo [CC-124](https://haixuan.atlassian.net/browse/CC-124); CI repository hiện không chạy toàn bộ dịch vụ.

Các lớp kiểm thử Spring được giữ lại. Việc dọn tài liệu không xác nhận chúng đã chạy hoặc toàn hệ thống đã hoạt động.
