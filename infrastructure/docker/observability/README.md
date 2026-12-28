# Quan sát hệ thống trên máy phát triển

Chỉ dùng dữ liệu giả. Các ứng dụng chạy trực tiếp trên máy, Prometheus và Grafana chạy trong Docker Desktop. Cần đường dẫn từ container tới máy qua `host.docker.internal`. Trên môi trường khác, kiểm tra kết nối trước, không mở cổng ứng dụng ra mạng công cộng.

## Chạy trên Windows

Prometheus và Grafana dùng chung [Compose của platform](../platform/compose.yml) với PostgreSQL, RabbitMQ và Mailpit trong project `codechallenging-local`. Profile `monitoring` là tùy chọn. Khi chỉ cần bật giám sát, chạy riêng lệnh Docker Compose bên dưới từ thư mục `infrastructure/docker/platform`. Lần đầu bật sẽ tạo hai container dịch vụ nếu chưa có. Các lần sau dùng lại container hiện có.

Chọn một trong hai cách khởi động backend dưới đây. Khi đổi cổng HTTP trong `.env` của platform, cập nhật target tương ứng trong [prometheus.yml](prometheus.yml). Script kiểm chứng đọc cổng từ `.env`.

### Tài khoản Grafana

Từ gốc repo, chạy lệnh sau khi nâng cấp hoặc chuẩn bị file cấu hình lần đầu. Nếu đã chạy `setup` với phiên bản này thì bỏ qua. Lệnh chỉ cập nhật file cấu hình local `infrastructure/docker/platform/.env` từ [file mẫu](../platform/.env.example), giữ mật khẩu hiện có và không khởi động Docker.

```powershell
python infrastructure/docker/platform/platform_stack.py init-env
```

Mở `infrastructure/docker/platform/.env` trên máy bằng trình soạn thảo. Dùng hai giá trị đầu trong bảng để đăng nhập. Giữ file này ngoài Git. Nếu đã đặt biến cùng tên trong PowerShell, mở phiên mới để Compose đọc đúng file như script kiểm tra.

| Biến | Mặc định và cách dùng |
| --- | --- |
| `GRAFANA_ADMIN_USERNAME` | `admin`. Có thể đổi trước lần chạy đầu, ví dụ `monitor_admin`. Dùng chữ ASCII, số, dấu chấm, gạch dưới và gạch ngang, bắt đầu bằng chữ hoặc số. |
| `GRAFANA_ADMIN_PASSWORD` | `init-env` và `setup` sinh 48 ký tự hex ngẫu nhiên nếu thiếu hoặc trống. Nếu tự đặt, dùng 16–128 ký tự gồm chữ ASCII, số và `._@!%+=-`. Không dùng lại mật khẩu DB hoặc RabbitMQ. |
| `GRAFANA_PORT` | `13000`, cổng giao diện và API Grafana trên loopback. |
| `PROMETHEUS_PORT` | `19090`, cổng Prometheus trên loopback. Tài khoản Grafana chỉ áp dụng cho Grafana. |

Ghi mỗi dòng theo dạng `TEN_BIEN=gia_tri`, không thêm dấu nháy. Sau khi chỉnh, chạy lại `init-env` để kiểm tra. Khi đổi cổng, thay số cổng trong các liên kết bên dưới. `verify.py --monitoring` tự đọc cả bốn biến.

**Lần đầu và nâng cấp từ chế độ ẩn danh.** Chạy lệnh Compose bên dưới để tạo lại container với cấu hình mới. Mở Grafana, nhập username và password trong file. Grafana lưu tài khoản trong volume `grafana-data`. Các biến quản trị chỉ khởi tạo tài khoản khi cơ sở dữ liệu Grafana còn mới.

**Đổi mật khẩu khi đã có tài khoản.** Đăng nhập Grafana, vào hồ sơ cá nhân để đổi mật khẩu, sau đó cập nhật `GRAFANA_ADMIN_PASSWORD` tương ứng trong file để script kiểm tra tiếp tục đăng nhập được. Nếu gặp 401, đối chiếu tài khoản đang lưu trong Grafana và các biến PowerShell. Giữ volume để bảo toàn dữ liệu.

### Backend chạy bằng IntelliJ

1. Bật Docker Desktop. Nếu chưa chuẩn bị PostgreSQL, RabbitMQ, Mailpit và file môi trường, làm theo [hướng dẫn platform](../platform/README.md) đến bước `setup` và `init-service-env`.
2. Trong **Run → Edit Configurations**, chọn cấu hình Spring Boot của từng module. Nạp `.env.local` của module và đặt **Active profiles** thành `local,observe`. Nếu dùng cấu hình Java Application, đặt **VM options** thành `-Dspring.profiles.active=local,observe` và giữ các tùy chọn khác. Khởi động lại những ứng dụng vừa đổi profile.
3. Chạy Discovery, Auth, User, Problem, Submission, Judging và Gateway. Nếu các ứng dụng đã chạy đúng profile, giữ nguyên. Không chạy thêm `platform_stack.py start`.
4. Chọn **một** lệnh theo thư mục PowerShell hiện tại.

Từ gốc repository:

```powershell
docker compose --env-file infrastructure/docker/platform/.env -f infrastructure/docker/platform/compose.yml --profile monitoring up -d prometheus grafana
```

Từ `infrastructure/docker/observability`:

```powershell
docker compose --env-file ../platform/.env -f ../platform/compose.yml --profile monitoring up -d prometheus grafana
```

Từ `infrastructure/docker/platform`:

```powershell
docker compose --env-file .env --profile monitoring up -d prometheus grafana
```

**Nếu đang chạy [Identity qua HTTPS](../../../backend/user-service/README.md)**, giữ cấu hình chứng thư và quyền hiện có. Thêm `observe` vào `local,identity` chỉ bật endpoint. Ba target Gateway, Auth và User cần cấu hình scrape HTTPS với chứng thư tin cậy tương ứng. Cấu hình HTTP đi kèm chưa hỗ trợ trường hợp này. Không tắt xác minh TLS.

### Backend chạy bằng script

Chuẩn bị JDK 21, Docker, Python và venv có Pika theo [hướng dẫn platform](../platform/README.md). Chạy từ gốc repo khi bảy ứng dụng đã dừng.

```powershell
Set-Location infrastructure/docker/platform
$py = ".\build\venv\Scripts\python.exe"
& $py platform_stack.py setup
if ($LASTEXITCODE -ne 0) { throw 'Lỗi setup' }
& $py platform_stack.py build
if ($LASTEXITCODE -ne 0) { throw 'Lỗi build' }
$env:CC_OBSERVE = '1'
& $py platform_stack.py start
if ($LASTEXITCODE -ne 0) { throw 'Lỗi start' }
docker compose --env-file .env --profile monitoring up -d prometheus grafana
if ($LASTEXITCODE -ne 0) { throw 'Lỗi khởi động giám sát' }
& $py ../observability/evidence.py
if ($LASTEXITCODE -ne 0) { throw 'Lượt E05 thất bại' }
```

### Đọc bằng chứng E05

Mỗi lần chạy `evidence.py` tạo một thư mục mới `infrastructure/docker/platform/build/e05/<mã lượt>/`. Script lần lượt chạy smoke, kiểm tra hợp đồng, HTTP, RabbitMQ, Identity HTTPS và truy vấn Grafana. Không chạy song song vì các lượt dùng chung hàng đợi chẩn đoán. Nếu một bước lỗi, script dừng và lượt đó không có `E05.md`. Khắc phục lỗi rồi chạy lại toàn bộ `evidence.py`. Nếu thiếu mẫu HTTP, đợi hai chu kỳ scrape trước khi thử lại.

Chỉ mở `E05.md` theo đường dẫn in ra khi lệnh thành công. Các lượt trước là lịch sử. Mỗi JSON ghi mã lượt, tên bước và hai giá trị SHA-256 cho nhóm bảy JAR và nhóm script. Trước khi xuất báo cáo, script kiểm tra lại phiên bản và đối chiếu từng JSON. Dùng đúng các JAR vừa build để khởi động dịch vụ, vì mã băm phản ánh tệp trên đĩa. Sơ đồ ghi thứ tự hoàn tất quan sát từ log, có thể gồm nhiều lời gọi Auth trong một request. ID dùng để nối log nằm trong JSON local. Khi bàn giao chỉ chia sẻ sơ đồ đã lọc, số ca, phạm vi quét và số lần khớp. Lỗi mô phỏng của consumer dẫn đến NACK và giao lại cùng sự kiện. Đây là phép thử tầng vận chuyển.

Mỗi dòng PromQL báo số mẫu tức thời và số mẫu hữu hạn. Giá trị 0 hữu hạn vẫn là một mẫu. Kết quả rỗng, NaN và vô cực không chứng minh có phép đo hữu dụng. Yêu cầu có mẫu cho kết nối, HTTP, P95 và JVM. Phần 5xx, Worker và AI có thể trống khi chưa phát sinh sự kiện. Cần kiểm tra lại sau khi có luồng nghiệp vụ.

### Kiểm tra và dừng giám sát

Chờ ít nhất 20 giây. Mở [Grafana](http://127.0.0.1:13000/d/service-monitoring) và [Prometheus targets](http://127.0.0.1:19090/targets). Với bảy ứng dụng HTTP ở cổng mặc định, kiểm tra cả bảy target đều UP. Grafana yêu cầu đăng nhập. Không đưa hai cổng này qua reverse proxy. Biểu đồ chưa có số đo sẽ để trống.

Từ `infrastructure/docker/platform`, chạy `python ../observability/verify.py --monitoring` để kiểm tra tự động. Để dừng riêng giám sát, chạy `docker compose --env-file .env --profile monitoring stop grafana prometheus`. Nếu đã dùng launcher, dừng Java bằng `& $py platform_stack.py stop` khi cần và xóa biến của phiên bằng `Remove-Item Env:CC_OBSERVE`. Nếu dùng IntelliJ, dừng ứng dụng trong IDE.

## Hợp đồng truy vết

- Gateway thay context W3C và X-Request-ID do bên ngoài gửi. X-Request-ID là UUID của lần nhận HTTP. traceId dài 32 chữ số hex dùng để nối các span và lỗi D21. Các ID này không cấp quyền. HTTP client nội bộ dùng builder do Spring cấu hình. OAuth bên ngoài không nhận context nội bộ.
- JSON vận hành dùng service, operation, outcome, duration theo mili giây, traceId và requestId khi có. Không đưa URL thô, header, body, nội dung lỗi tùy ý hay mã người học vào sự kiện thao tác. Vẫn phải kiểm tra log của thư viện và đường lỗi bằng dấu nhận biết.
- V7 của Auth lưu source_trace_id và request_id trong giao dịch tạo profile_outbox. Lần giao sau nối trace mới với nguồn qua sourceTraceId và dùng lại requestId. ACK xóa metadata trong cùng giao dịch cập nhật delivered_at. Lỗi rollback giữ metadata để thử lại. Hàng cũ có thể thiếu ID nguồn. Bảng này gửi HTTP, không phải outbox chấm bài.
- Theo [D22](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903), submission ID tương ứng receiptId. Retry tạo attemptId khác trong cùng judgingRunId. Chấm lại tạo judgingRunId mới. Giữ eventId cho giao lại. Không thêm trường vào JSON v1. Bài thử Pika dùng traceparent và x-request-id trong AMQP headers, phát fixture qua routing key chẩn đoán rồi NACK, nhận lại và ACK. Khi có outbox chấm, chủ DB cần ghi metadata cùng outbox và khôi phục khi publish. Observation của Spring AMQP không tự lưu metadata qua giao dịch DB.
- Theo [D24](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323530), requestId và attemptId nghiệp vụ AI ánh xạ thành aiRequestId và aiAttemptId trong log. Không ghi prompt, token truy cập, nội dung trả lời, test ẩn hoặc chi tiết điểm. Usage lưu riêng theo quyền, không suy ra lượt trừ từ số lần gọi model.

## Chỉ số và bằng chứng

| Tên Micrometer | Phép đo | Nguồn hiện tại |
| --- | --- | --- |
| http.server.requests, http.client.requests | Timer theo route mẫu, phương thức và trạng thái | Actuator và builder đã instrument |
| cc.submission.accept, cc.submission.publish.delay | Tiếp nhận và khoảng từ biên nhận đến phát message | Điểm tích hợp Submission |
| cc.judging.queue.wait, cc.judging.delivery.wait | Biên nhận đến Worker, phát message đến Worker | JudgingMetrics, đồng hồ giả trong test |
| cc.judging.sandbox.setup, cc.judging.compile, cc.judging.run, cc.judging.test.execution | Timer độc lập cho chuẩn bị, compile, toàn giai đoạn run và từng test | JudgingMetrics, chưa chạy sandbox |
| cc.judging.cpu.seconds, cc.judging.active, cc.judging.retry, cc.judging.redelivery | CPU, số việc đang xử lý, thử lại và giao lại | JudgingMetrics |
| cc.judging.end.to.end | Biên nhận đến lưu xong kết quả ở server | SubmissionMetrics, chưa gồm giao diện |
| cc.ai.request, cc.ai.first.content, cc.ai.retrieval, cc.ai.generation, cc.ai.validation | Từ tiếp nhận gốc qua cả retry, nội dung hữu ích đầu tiên chỉ khi stream, thời gian từng công đoạn | Hợp đồng mô phỏng |
| cc.ai.retry, cc.ai.timeout, cc.ai.tokens, cc.ai.cost | Số lần, token theo direction in/out, chi phí biết được | Hợp đồng mô phỏng |

Timer xuất giây trên Prometheus. Không cộng P95 từng đoạn hoặc cộng CPU vào thời gian thực. Thời gian client phải đo riêng. Không dùng ID, URL động, email hay thông tin người học làm nhãn. Dùng đồng hồ đơn điệu trong tiến trình và UTC giữa máy, báo lệch đồng hồ khi mốc đảo thứ tự.

Theo [D14 §4–5](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323074), E05 cần nối được 100% ca kiểm soát. `verify.py` xuất JSON cho HTTP lỗi và các truy vấn Grafana. `verify_identity.py` kiểm tra HTTPS thành công, quyền và lỗi phụ thuộc trên DB tạm. Chạy lại với submit, retry, rejudge, Worker và AI thật khi có consumer. Đo tải theo CC-123.

[D10 RT-08–10](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668085) đặt thời hạn log ứng dụng 30 ngày, audit 180 ngày và usage 12 tháng. File stdout local được launcher ghi lại mỗi lần start, không phải kho lưu trữ dài hạn. Prometheus local giới hạn 7 ngày hoặc 512 MB. Không dùng cấu hình này cho production.

## Căn cứ kỹ thuật

Đối chiếu ngày 28/12/2026 với [Spring Boot 3.5 Tracing](https://docs.spring.io/spring-boot/3.5/reference/actuator/tracing.html) và [Metrics](https://docs.spring.io/spring-boot/3.5/reference/actuator/metrics.html) do Spring công bố. Đây là tài liệu chính thức cho cơ chế builder, bridge và registry. Bằng chứng runtime phụ thuộc bản build thực chạy.

Micrometer Tracing bridge OpenTelemetry và registry Prometheus dùng BOM Spring Boot, giấy phép Apache-2.0. Prometheus dùng Apache-2.0, Grafana OSS dùng AGPL-3.0. Chạy local không cần dịch vụ trả phí. Chi phí tài nguyên là JVM, hai container, chuỗi thời gian và dung lượng log. Khi gỡ, dừng Compose, bỏ profile observe và gỡ hai dependency cùng cấu hình liên quan. Không đảo migration đã áp dụng bằng cách sửa file cũ.
