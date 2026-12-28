# Hạ tầng cục bộ

Xem [Truy vết và giám sát dịch vụ](docker/observability/README.md) để bật quan sát cho bảy module trên máy phát triển.

Để chạy bảy module với DB và quyền riêng, dùng [hạ tầng Docker và kiểm thử tích hợp](docker/platform/README.md). Các lệnh phía dưới chỉ dùng khi cần chạy riêng hạ tầng cũ.

Hai cấu hình Docker Compose tách biệt cho PostgreSQL/pgAdmin và RabbitMQ. Chúng cung cấp dịch vụ phụ trợ cục bộ, chưa phải cấu hình triển khai toàn bộ CodeChallenging.

## Chuẩn bị cấu hình

Từ gốc repository, chỉ sao chép mẫu khi file đích chưa tồn tại, rồi điền mật khẩu cục bộ. Chạy lại bước này giữ nguyên cấu hình đã có.

Bash:

```bash
for stack in postgres rabbitmq; do
  dst="infrastructure/docker/$stack/.env"
  [ -e "$dst" ] || cp "infrastructure/docker/$stack/.env.example" "$dst"
done
```

PowerShell:

```powershell
foreach ($stack in 'postgres', 'rabbitmq') {
  $dst = "infrastructure/docker/$stack/.env"
  if (-not (Test-Path -LiteralPath $dst)) {
    Copy-Item -LiteralPath "infrastructure/docker/$stack/.env.example" -Destination $dst
  }
}
```

Hai file `.env` được Git ignore. Mẫu mô tả tài khoản, DB và cổng host. Điền mật khẩu local trước khi dùng. Nếu khởi động lại tập dữ liệu cũ, dùng thông tin đăng nhập đã khởi tạo volume.

## Kiểm tra và chạy

```bash
docker compose --env-file infrastructure/docker/postgres/.env -f infrastructure/docker/postgres/compose.yml config --quiet
docker compose --env-file infrastructure/docker/rabbitmq/.env -f infrastructure/docker/rabbitmq/compose.yml config --quiet
docker compose --env-file infrastructure/docker/postgres/.env -f infrastructure/docker/postgres/compose.yml up -d
docker compose --env-file infrastructure/docker/rabbitmq/.env -f infrastructure/docker/rabbitmq/compose.yml up -d
```

Các cổng chỉ bind vào `127.0.0.1`: PostgreSQL 5432, pgAdmin 5050, RabbitMQ AMQP 5672 và giao diện quản lý 15672. Ứng dụng chạy trên máy host kết nối qua localhost; container khác cần dùng mạng Docker phù hợp, không dùng localhost của chính container đó. Lệnh `config --quiet` chỉ xác thực cấu hình; không chứng minh container đã chạy hoặc kết nối được ứng dụng.

Tạm dừng bằng cùng các tham số `--env-file`/`-f`, thay `up -d` bằng `stop`; tiếp tục các container đã có bằng `start`. Hai lệnh này giữ container cùng trạng thái lưu trữ của chúng.

`down` là thao tác tháo stack và xóa container/network, không phải tạm dừng. Bỏ `-v` chỉ giữ volume: PostgreSQL có volume đặt tên, còn cấu hình hiện tại chưa bảo đảm phục hồi trạng thái RabbitMQ/pgAdmin sau `down` rồi `up` hoặc tái tạo container. Sao lưu và thiết kế lưu trữ bền vững trước khi cần chu kỳ đó; không thêm `-v` nếu cần giữ volume.

## Tương thích cấu hình cũ

- Project name giữ `postgres-container` và `rabbitmq-container` như hai thư mục Compose trước khi chuyển, nên volume PostgreSQL mặc định vẫn là `postgres-container_postgres_data`.
- Nếu trước đây dùng `-p` hoặc `COMPOSE_PROJECT_NAME` khác, tiếp tục truyền đúng tên cũ để dùng đúng tài nguyên.
- Với volume đã có dữ liệu, điền thông tin đăng nhập tương ứng; biến POSTGRES_PASSWORD không tự đổi mật khẩu bên trong database đã khởi tạo.
- File `backend/.env` cũ không được cấu hình Compose/Spring tham chiếu nên được bỏ; cấu hình Docker mới nằm cạnh từng Compose. Spring không tự đọc các file này: xem [backend](../backend/README.md).
- [reference-schema.sql](database/reference-schema.sql) giữ để đối chiếu, không được mount hoặc chạy tự động. Hai Compose cũ không provision các DB riêng.

Đợt sắp xếp này xác thực Compose bằng dữ liệu môi trường kiểm tra; không tự khởi động, dừng, xóa container hoặc volume đang có.

## Nguồn

Đối chiếu ngày 17/12/2026 với cấu hình cũ trong Git và tài liệu chính thức của Docker: [project name](https://docs.docker.com/compose/how-tos/project-name/) và [nội suy biến môi trường](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/), [stop](https://docs.docker.com/reference/cli/docker/compose/stop/) và [down](https://docs.docker.com/reference/cli/docker/compose/down/). Đây là nguồn sơ cấp về hành vi Compose; không thay bằng chứng chạy hệ thống.
