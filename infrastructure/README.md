# Hạ tầng cục bộ

Hai cấu hình Docker Compose tách biệt cho PostgreSQL/pgAdmin và RabbitMQ. Chúng cung cấp dịch vụ phụ trợ cục bộ, chưa phải cấu hình triển khai toàn bộ CodeChallenging.

## Chuẩn bị cấu hình

Từ gốc repository, sao chép mẫu và điền mật khẩu cục bộ:

```bash
cp infrastructure/docker/postgres/.env.example infrastructure/docker/postgres/.env
cp infrastructure/docker/rabbitmq/.env.example infrastructure/docker/rabbitmq/.env
```

Trên PowerShell dùng `Copy-Item` thay cho `cp` nếu cần. Hai file `.env` được Git ignore; mẫu chứa mật khẩu rỗng để bắt buộc điền trước khi sử dụng.

## Kiểm tra và chạy

```bash
docker compose --env-file infrastructure/docker/postgres/.env -f infrastructure/docker/postgres/compose.yml config --quiet
docker compose --env-file infrastructure/docker/rabbitmq/.env -f infrastructure/docker/rabbitmq/compose.yml config --quiet
docker compose --env-file infrastructure/docker/postgres/.env -f infrastructure/docker/postgres/compose.yml up -d
docker compose --env-file infrastructure/docker/rabbitmq/.env -f infrastructure/docker/rabbitmq/compose.yml up -d
```

PostgreSQL dùng cổng 5432, pgAdmin 5050, RabbitMQ AMQP 5672 và giao diện quản lý 15672. Lệnh `config --quiet` chỉ xác thực cấu hình; không chứng minh container đã chạy hoặc kết nối được ứng dụng.

Dừng bằng cùng các tham số `--env-file`/`-f`, thay `up -d` bằng `down`. Không thêm `-v` nếu cần giữ dữ liệu.

## Tương thích cấu hình cũ

- Project name giữ `postgres-container` và `rabbitmq-container` như hai thư mục Compose trước khi chuyển, nên volume PostgreSQL mặc định vẫn là `postgres-container_postgres_data`.
- Nếu trước đây dùng `-p` hoặc `COMPOSE_PROJECT_NAME` khác, tiếp tục truyền đúng tên cũ để dùng đúng tài nguyên.
- Với volume đã có dữ liệu, điền thông tin đăng nhập tương ứng; biến POSTGRES_PASSWORD không tự đổi mật khẩu bên trong database đã khởi tạo.
- File `backend/.env` cũ không được cấu hình Compose/Spring tham chiếu nên được bỏ; cấu hình Docker mới nằm cạnh từng Compose. Spring không tự đọc các file này: xem [backend](../backend/README.md).
- [reference-schema.sql](database/reference-schema.sql) giữ để đối chiếu, không được mount hoặc chạy tự động. Chưa provision toàn bộ database riêng của service.

Đợt sắp xếp này xác thực Compose bằng dữ liệu môi trường kiểm tra; không tự khởi động, dừng, xóa container hoặc volume đang có.

## Nguồn

Đối chiếu ngày 17/12/2026 với cấu hình cũ trong Git và tài liệu chính thức của Docker: [project name](https://docs.docker.com/compose/how-tos/project-name/) và [nội suy biến môi trường](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/). Đây là nguồn sơ cấp về hành vi Compose; không thay bằng chứng chạy hệ thống.
