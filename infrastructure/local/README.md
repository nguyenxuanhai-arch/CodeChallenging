# Chạy CodeChallenging trên máy phát triển

Dùng dữ liệu giả. Cần JDK 21 có `java`, `jps`, Python 3.10+, Docker Compose v2 hỗ trợ `--wait` và mạng tải dependency lần đầu. Maven Wrapper 3.9.11 đóng gói từng module. Java chạy trực tiếp trên máy. Docker chỉ chạy PostgreSQL 16 và RabbitMQ 3.13.7 Management.

## Khởi động từ repo sạch

Từ thư mục gốc, chạy trong PowerShell:

```powershell
cd infrastructure/local
python -m venv build/venv
$py = ".\build\venv\Scripts\python.exe"
& $py -m pip install pika==1.3.2
& $py local.py setup
& $py local.py build
& $py local.py start
& $py local.py status
& $py local.py smoke
& $py local.py stop
```

Trên Linux dùng `python3 -m venv build/venv` và thay `& $py` bằng `build/venv/bin/python`. Pika chỉ dùng cho phép thử AMQP. Sau khi dừng, dùng lại `start`, không cần chạy lại build nếu source chưa đổi. Chạy `stop` trước khi build lại. Chỉ dùng một bản chạy trên cùng máy.

- `setup` sinh mật khẩu riêng trong `.env` lần đầu. Không chép `.env.example`. Giữ file cùng volume, không gửi log thô hay nội dung biến. Project Compose `cc56-local` tách khỏi hai Compose cũ để không cấp lại quyền trên DB có sẵn. Chỉ dùng Docker Engine local.
- `setup` cũng là bước seed có thể chạy lại. Tạo sáu DB, role và tài nguyên kiểm tra AMQP. Không nạp SQL tham khảo. Hibernate update chỉ phục vụ DB thử. Chưa có migration nghiệp vụ hay dữ liệu người dùng thật.
- `build` chạy clean verify, cần DB đã setup. `start` đợi health từng ứng dụng, 6 client Eureka và probe Gateway. `stop` nhận diện JVM do script tạo bằng mã riêng qua jps rồi dừng hai container, giữ volume. Trên Windows JVM bị kết thúc trực tiếp. Không dùng để vận hành production.
- `smoke` cần bảy health UP, đúng service và port, GET `/local/problem-health` qua Gateway trả UP, route ngoài danh sách trả 404. Ghi một dòng giả trên từng DB rồi rollback. Kiểm 30 kết nối chéo bị từ chối. Phát message ngẫu nhiên, kiểm confirm, consume, ACK và bốn lỗi ACL 403.
- Mặc định không mở API cũ hoặc v1. Để thử tương thích, dùng `start --legacy` sau khi dừng rồi `smoke --legacy`. Chỉ Gateway nhận thêm profile legacy và chỉ chuyển POST login, register, refresh dưới `/api/auth`. Không suy ra G07 hay nghiệp vụ Auth đã đạt.

## Kết nối và quyền

Tất cả cổng host dưới đây chỉ dùng trên loopback. Không đưa máy chạy vào mạng chia sẻ hoặc dùng thông tin thật. Các service cũ chưa hoàn tất kiểm quyền D25.

| Thành phần | Địa chỉ hoặc quyền |
| --- | --- |
| Eureka, Gateway | 8761 và 8080 |
| Auth, User, Problem, Submission, Judging | 8081 đến 8085 theo thứ tự |
| PostgreSQL | 15432. Role `<owner>_app` có CONNECT và quyền tạo bảng trong public của `<owner>_db` |
| Owner | auth, user, problem, submission, learning, ai_tutor. Hai owner cuối chỉ có DB |
| AMQP, Management | 15673 và 15674. Vhost `cc-local` |
| Submission | Chỉ ghi exchange `cc.local.probe`, routing key thử `probe` |
| Judging | Chỉ đọc queue `cc.local.probe.jobs`, không có quyền DB |

Không dùng probe làm topology chấm bài. Để debug một module bằng IDE, dừng bản chạy của script, chạy setup rồi đặt profile local và biến theo hàm `service_env` trong [local.py](local.py). DB nhận SPRING_DATASOURCE_URL, DB_USERNAME, DB_PASSWORD. Auth thêm JWT_SECRET. Hai client AMQP nhận AMQP_USER, AMQP_PASSWORD và SPRING_RABBITMQ_HOST/PORT. Không cấp tài khoản quản trị cho JVM.

## Khắc phục lỗi

- Port bận hoặc JVM còn chạy: xem `status`, `jps -lv`, dùng `stop` cho bản do script tạo. Không dừng tiến trình lạ.
- DB từ chối hoặc broker trả 401: kiểm tra đúng project, volume và file .env gốc. Khôi phục file đúng rồi chạy setup. Không xóa volume để sửa lỗi đăng nhập.
- Maven lỗi: kiểm tra JDK 21, Maven Central và `build/<module>-verify.log`. Lỗi health xem `build/<module>.log`.
- Gateway 503 hoặc thiếu đăng ký: xem Eureka tại http://127.0.0.1:8761, kiểm tra Problem 8083 và chờ cache Discovery cập nhật. Nếu 404, đối chiếu chính xác method, path và profile.
- Nếu start ngắt giữa chừng, chạy stop trước khi thử lại. Nếu container bị xóa, chạy setup để cấp lại topology trước khi start.

## Căn cứ

[CC-56](https://haixuan.atlassian.net/browse/CC-56), thiết kế nội bộ CodeChallenging [D19 §3–4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668561), [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) và [D30 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7669057), tháng 12/2026. Đây là nguồn chuẩn về phân quyền và môi trường. Kết quả smoke chỉ áp dụng cho cấu hình local, không thay thế kiểm chứng E07 của CC-124.
