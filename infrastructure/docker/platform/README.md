# Hạ tầng Docker CodeChallenging

Dùng dữ liệu giả. Cần JDK 21 có `java`, `jps`, Python 3.10+, Docker Compose v2 hỗ trợ `--wait` và mạng tải dependency lần đầu. Maven Wrapper 3.9.11 đóng gói từng module. Java chạy trực tiếp trên máy. Docker chạy PostgreSQL 16, RabbitMQ 3.13.7 Management và Mailpit.

## Chạy hạ tầng Docker

Từ thư mục này, chạy `python platform_stack.py setup` để bật PostgreSQL, RabbitMQ và Mailpit, đồng thời cấp database và quyền ứng dụng theo `.env`. Dừng hạ tầng bằng `docker compose --env-file .env stop`. Project Compose giữ tên `codechallenging-local` và tiếp tục dùng volume hiện tại.

Chạy Java riêng theo [hướng dẫn backend](../../../backend/README.md), với `.env.local` nằm trong từng module.

## Giám sát tùy chọn

Prometheus và Grafana nằm trong cùng project `codechallenging-local`. Chuẩn bị CA bằng bước `init-service-env` sau setup trước khi bật monitoring. Chạy `python platform_stack.py init-env` để bổ sung tài khoản và cổng vào `.env` hiện có. Xem [hướng dẫn giám sát](../observability/README.md), rồi chạy `docker compose --env-file .env --profile monitoring up -d prometheus grafana` từ thư mục này. Khi chạy Java qua launcher, đặt `$env:CC_OBSERVE = '1'` trước bước `start`. Nếu dùng IntelliJ, xem cách bật profile trong hướng dẫn giám sát. Không chạy cả hai cách trên cùng cổng.

## Kiểm thử tích hợp trên máy phát triển

Từ thư mục gốc, chạy trong PowerShell:

```powershell
cd infrastructure/docker/platform
python -m venv build/venv
$py = ".\build\venv\Scripts\python.exe"
& $py -m pip install pika==1.3.2
& $py platform_stack.py setup
& $py platform_stack.py build
& $py platform_stack.py start
& $py platform_stack.py status
& $py platform_stack.py smoke
& $py platform_stack.py stop
```

Trên Linux dùng `python3 -m venv build/venv` và thay `& $py` bằng `build/venv/bin/python`. Pika chỉ dùng cho phép thử AMQP. Sau khi dừng, dùng lại `start`, không cần chạy lại build nếu source chưa đổi. Chạy `stop` trước khi build lại. Chỉ dùng một bản chạy trên cùng máy.

- `setup` tạo `.env` từ [file mẫu](.env.example), điền cấu hình kết nối mặc định và sinh 11 mật khẩu riêng (gồm Grafana) khi chạy lần đầu. Với file đang dùng, setup bổ sung biến còn thiếu và giữ nguyên mật khẩu. Giữ file `.env` thật cùng volume local.
- `setup` cũng là bước seed có thể chạy lại. Tạo sáu DB, role và tài nguyên kiểm tra AMQP. Không nạp SQL tham khảo. Auth chạy migration Flyway khi khởi động. Chỉ dùng DB thử và dữ liệu giả.
- `build` chạy clean verify, cần DB đã setup. Auth và Problem dùng hai container PostgreSQL 16 tạm trên cổng loopback ngẫu nhiên với DB `auth_test` và `problem_test`. Build dừng nếu thiếu báo cáo CatalogTests hoặc có ca bị bỏ qua. Container tự xóa sau kiểm thử. `start` chỉ mở JVM, đợi health từng ứng dụng, 6 client Eureka và probe Gateway. `stop` chỉ dừng JVM do script tạo. Dùng `docker compose --env-file .env stop` khi muốn dừng hạ tầng Docker.
- `smoke` cần bảy health UP, đúng service và port, GET `/local/problem-health` qua Gateway trả UP, route ngoài danh sách trả 404. Ghi một dòng giả trên từng DB rồi rollback. Kiểm 30 kết nối chéo bị từ chối. Phát message ngẫu nhiên, kiểm confirm, consume, ACK và bốn lỗi ACL 403.
- Gateway chuyển tiếp Auth, hồ sơ cá nhân và danh mục đề qua Eureka trên HTTPS. Xem [cấu hình chung](../../../backend/README.md). Setup tạo schema auth_v1, user_v1 và problem_v1 theo từng chủ DB. Flyway chạy tại các service sở hữu migration.

Project mới dùng volume PostgreSQL riêng. Nếu còn stack local tên cũ chạy, dừng stack đó để nhường cổng. Volume cũ được giữ nguyên. Setup tiếp tục dùng file .env hiện có.

## File cấu hình

- Stack tích hợp đọc `.env` theo [file mẫu](.env.example). Launcher chuyển các giá trị sang biến Spring cho từng JVM. `JAVA_HOME` và `PATH` thuộc môi trường máy dùng để chạy JDK, Maven Wrapper, Python, Node và Docker.
- Stack mặc định gửi email thử qua Mailpit ở [hộp thư local](http://127.0.0.1:8025). Khi dùng SMTP thử bên ngoài, đặt `AUTH_SMTP_MODE=custom` và điền nhóm `AUTH_EXTERNAL_SMTP_*` trong file .env của stack.
- Refresh và callback OAuth cần origin HTTPS cùng host với API qua proxy local. Điền `AUTH_ORIGIN`, `AUTH_GOOGLE_*` và `AUTH_GITHUB_*` trong file của cách chạy đang dùng. Callback theo mẫu `{origin}/api/v1/auth/oauth/{provider}/callback`.
- Frontend đọc `.env.development.local` theo [mẫu frontend](../../../frontend/.env.development.local.example). Chạy `npm ci` và `npm start` trong `frontend`, rồi mở [preview](http://127.0.0.1:3000/preview/cc-58). Preview dùng dữ liệu mẫu. Có thể gọi Auth trực tiếp tại cổng 8081.
- Hai Compose độc lập cho PostgreSQL/pgAdmin và RabbitMQ có file mẫu và hướng dẫn riêng trong [README hạ tầng](../../README.md).

## Kết nối và quyền

Tất cả cổng host dưới đây chỉ dùng trên loopback. Không đưa máy chạy vào mạng chia sẻ hoặc dùng thông tin thật. Các service cũ chưa hoàn tất kiểm quyền D25.

| Thành phần | Địa chỉ hoặc quyền |
| --- | --- |
| Eureka, Gateway | 8761 và 8080 |
| Auth, User, Problem, Submission, Judging | 8081 đến 8085 theo thứ tự |
| PostgreSQL | 15432. Role `<owner>_app` có CONNECT và quyền tạo bảng trong public của `<owner>_db` |
| Owner | auth, user, problem, submission, learning, ai_tutor. Hai owner cuối chỉ có DB |
| AMQP, Management | 15673 và 15674. Vhost `codechallenging-local` |
| Submission | Chỉ ghi exchange `local.diagnostics.submission`, routing key thử `probe` |
| Judging | Chỉ đọc queue `local.diagnostics.judging`, không có quyền DB |

Các cổng trong bảng là giá trị mặc định của `.env`. Launcher lấy host, cổng và tên DB để dựng JDBC URL, lấy địa chỉ và cổng Discovery để dựng Eureka URL. Dừng stack trước khi đổi cổng. Việc đổi tên project, DB hoặc tài khoản có thể cần chuyển dữ liệu và quyền trên volume đã dùng.

Probe phục vụ kiểm tra kết nối và quyền. Launcher cấp cấu hình theo module từ [platform_stack.py](platform_stack.py).

| Module | Biến kết nối nhận từ launcher |
| --- | --- |
| Tất cả | `SPRING_PROFILES_ACTIVE`, `SERVER_ADDRESS`, `SERVER_PORT` |
| Gateway, Auth, User, Problem, Submission, Judging | `EUREKA_URL` |
| Auth, User, Problem, Submission | `SPRING_DATASOURCE_URL`, `DB_USERNAME`, `DB_PASSWORD` của DB riêng |
| Submission, Judging | `SPRING_RABBITMQ_HOST`, `SPRING_RABBITMQ_PORT`, `AMQP_VHOST`, `AMQP_USER`, `AMQP_PASSWORD` theo vai trò |
| Auth | SMTP, origin HTTPS và OAuth từ `.env` của stack |

### Debug bằng VS Code

Mỗi module backend có `.env.local.example` và dùng `.env.local` ngay trong thư mục service khi chạy riêng. Sau `setup`, chạy `platform_stack.py init-service-env` để tạo các file còn thiếu bằng tài khoản của môi trường hiện tại. Khi chưa có CA, lệnh bổ sung cấu hình TLS, chuyển tên biến Spring và giữ thông tin kết nối đã cấp. Sau lần khởi tạo, chỉnh file của service cần chạy. Launcher chạy cả stack đọc `infrastructure/docker/platform/.env`.

Nếu launcher đang chiếm cổng, chạy `platform_stack.py stop` để dừng các JVM tích hợp. Trong Run and Debug, chọn `<module> (local)` từ [launch.json](../../../.vscode/launch.json). Khởi động Discovery và dịch vụ đích trước khi thử Gateway. Với IDE khác, nạp `.env.local` vào cấu hình chạy Java. Các file thật được Git ignore. [Tài liệu Java Debugger của VS Code](https://code.visualstudio.com/docs/java/java-debugging#_launch)

## Khắc phục lỗi

- Port bận hoặc JVM còn chạy: xem `status`, `jps -lv`, dùng `stop` cho bản do script tạo. Không dừng tiến trình lạ.
- DB từ chối hoặc broker trả 401: kiểm tra đúng project, volume và file .env gốc. Khôi phục file đúng rồi chạy setup. Không xóa volume để sửa lỗi đăng nhập.
- Maven lỗi: kiểm tra JDK 21, Maven Central và `build/<module>-verify.log`. Lỗi health xem `build/<module>.log`.
- Gateway 503 hoặc thiếu đăng ký: xem [Eureka](https://127.0.0.1:8761), kiểm tra Problem 8083 và chờ cache Discovery cập nhật. Nếu 404, đối chiếu chính xác method, path và profile.
- Nếu start ngắt giữa chừng, chạy stop trước khi thử lại. Nếu container bị xóa, chạy setup để cấp lại topology trước khi start.

## Căn cứ

[CC-56](https://haixuan.atlassian.net/browse/CC-56), thiết kế nội bộ CodeChallenging [D19 §3–4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668561), [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) và [D30 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7669057), tháng 12/2026. Đây là nguồn chuẩn về phân quyền và môi trường. Kết quả smoke chỉ áp dụng cho cấu hình local, không thay thế kiểm chứng E07 của CC-124.
