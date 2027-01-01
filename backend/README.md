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
| [learning-service](learning-service/) | Lớp và thành viên | 8086 |
| [discovery-server](discovery-server/) | Eureka | 8761 |

Tên và cổng được đối chiếu với cấu hình trong repo; bảng không chứng nhận chức năng đã nghiệm thu.

## Cấu hình và công cụ

- Dùng Maven Wrapper có sẵn trong từng service: `./mvnw` trên Linux/macOS, `mvnw.cmd` trên Windows.
- Chạy riêng từng service từ IDE với file `.env.local` trong thư mục service. Sau bước setup của platform, chạy `python platform_stack.py init-service-env` tại `infrastructure/docker/platform` để tạo các file còn thiếu. Nạp file của từng module trong cấu hình chạy và dùng profile `local,observe`. Ví dụ Auth kết nối PostgreSQL tại `127.0.0.1:15432` theo cấu hình Docker mặc định.
- Để theo dõi bảy ứng dụng HTTPS bằng Grafana, dùng profile Spring `local,observe` và profile Docker Compose `monitoring` theo [hướng dẫn giám sát](../infrastructure/docker/observability/README.md).
- [Hạ tầng Docker](../infrastructure/docker/platform/README.md) gồm PostgreSQL, RabbitMQ và Mailpit. Stack tích hợp dùng file .env riêng đặt cạnh Compose.
- Auth, User, Problem và Submission dùng DB riêng. Judging nhận việc từ broker, không có datasource. Learning dùng DB riêng cho lớp, nhóm và thành viên. AI Tutor mới có DB dự phòng. Auth dùng Flyway trên schema auth_v1. Chỉ dùng dữ liệu giả.
- [SQL tham khảo](../infrastructure/database/reference-schema.sql) là lược đồ cũ giữ để đối chiếu, không phải migration và không được Compose tự nạp.

## Khởi động từ IntelliJ

[CC-162](https://haixuan.atlassian.net/browse/CC-162) thống nhất bảy ứng dụng theo [D19 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668561) và [D25 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679). Dùng dữ liệu giả và JDK 21.

1. Bật Docker Compose hiện có. Tạo schema riêng cho Auth, User và Problem theo [hướng dẫn platform](../infrastructure/docker/platform/README.md). Trên máy mới, chuẩn bị chứng thư trước khi bật monitoring. Giữ file môi trường và khóa riêng ngoài Git.
2. Trong Run → Edit Configurations chọn từng Spring Boot application. Active profiles là `local,observe`. Environment variables → Paths to .env files trỏ tới `.env.local` của chính module. Gateway và Discovery cũng tự đọc file khi chạy từ thư mục gốc hoặc thư mục module.
3. Chạy Discovery trước, tiếp theo Auth, User, Problem, Submission, Judging rồi Gateway. Chờ sáu client xuất hiện trên [Eureka](https://localhost:8761). Thử [danh sách đề](https://localhost:8080/api/v1/problems). Kiểm tra [Prometheus](http://127.0.0.1:19090/targets) nếu bật monitoring.
4. Bảy server dùng PKCS12 riêng qua `SERVER_SSL_KEY_STORE` và `SERVER_SSL_KEY_STORE_PASSWORD`. Client dùng truststore qua `EUREKA_CLIENT_TLS_TRUST_STORE` và mật khẩu tương ứng. Gateway dùng thêm `IDENTITY_PEER_CERT` cho Netty. Chỉ tin CA phát triển `backend/build/tls/ca.pem` trong client local. Không tắt kiểm tra TLS. Chứng thư dịch vụ có hạn 365 ngày. Khi thay CA, cấp lại cả bộ và khởi động lại Prometheus cùng bảy ứng dụng.

Ứng dụng mặc định yêu cầu HTTPS. Profile test riêng trong test resources không đóng gói vào JAR. Khi triển khai staging hoặc prod, cấp khóa và biến môi trường riêng, giới hạn mạng cho Eureka và API nội bộ, không tái sử dụng CA local. Địa chỉ Eureka do `EUREKA_URL` xác định. Tên dịch vụ được phân giải khi gọi, quyền workload và phiên vẫn phải kiểm tra ở API đích.

## Hợp đồng và kiểm chứng

[Bộ hợp đồng dùng chung](contracts/README.md) dẫn tới OpenAPI D21 cho Auth và Problem dành cho client. Xem [Auth v1](auth-service/README.md). [Problem](problem-service/README.md) cung cấp danh sách và chi tiết đề theo phiên bản. User bổ sung tạo và đọc hồ sơ chính chủ trong [cấu hình tích hợp danh tính](user-service/README.md). Các API hồ sơ, bài tập và test case cũ đã được gỡ. Đối chiếu bộ D21 với controller, Gateway và quyền thực tế khi triển khai các luồng liên quan.

Profile local kiểm tra routing qua Eureka bằng health của Problem. Gateway chuyển các đường dẫn Auth v1 tới Auth qua Eureka. Các dịch vụ dùng HTTPS trên cùng môi trường. Việc mở cho môi trường dùng chung chờ G07 trong [catalog](contracts/catalog.json). CC-124 phụ trách CI ứng dụng và E07.
