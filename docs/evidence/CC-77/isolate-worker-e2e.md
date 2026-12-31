# CC-77 · Worker chạy Isolate trên Linux

## Môi trường và cách chạy

Lượt kiểm chứng ngày 31/12/2026 dùng VM Hyper-V chuyên cho thử nghiệm.
Guest chạy Ubuntu 24.04, Linux 6.8.0-155-generic, Java 21.0.13.1,
Isolate 2.6 và cgroup v2 có các controller `cpu`, `memory`, `pids`.
Slot thử dùng box ID 0, UID 60000. Runtime C dùng digest trong
[runtime-lock.json](../../../backend/judging-service/src/main/resources/runtime-lock.json)
và được đặt trong thư mục chỉ đọc với tài khoản Worker.

Auth, Problem, Submission chạy qua HTTPS trên host. PostgreSQL 17 và
RabbitMQ 3.13.7 chạy trong container dùng một lần. Worker chạy từ JAR của
nhánh CC-77 trên guest và kết nối qua SSH reverse forwarding. Dữ liệu giả
được dựng từ receipt, run, outbox và phiên bản test trong DB. Lượt này kiểm
từ outbox đến kết quả Submission có hiệu lực. Cổng Gateway và API nộp bài
không tham gia lượt kiểm chứng này.

Trên Windows PowerShell 7, chuẩn bị JDK 21, Docker Desktop và SSH đã xác
minh host key. Build Auth và Problem trước. Script build Submission và
Judging, dùng slot thử riêng còn trống và tự dọn tiến trình, container thử.

```powershell
Push-Location backend/auth-service
.\mvnw.cmd -DskipTests package
Pop-Location
Push-Location backend/problem-service
.\mvnw.cmd -DskipTests package
Pop-Location
./docs/evidence/CC-77/verify-isolate-worker.ps1 `
    -guest '<user>@<linux-test-host>' `
    -privateKeyPath '<path-to-test-key>' `
    -knownHostsPath '<path-to-known-hosts>' `
    -hostKeyAlias '<verified-host-alias>'
```

## Kết quả ghi nhận

| Ca | Điều kiện fixture | Kết quả thật |
|---|---|---|
| Giới hạn tiến trình | C kiểm `RLIMIT_NPROC=64`, tạo tiến trình con có chặn và xác nhận `fork()` trả `EAGAIN` trước khi vượt trần. Fixture chờ toàn bộ tiến trình con. | PASS |
| Giới hạn tệp mở | C kiểm `RLIMIT_NOFILE=128`, mở tệp tới khi `open()` trả `EMFILE` và FD cao nhất đã mở là 127. | PASS |
| Worker chết giữa attempt | Gửi SIGKILL tới JVM khi tiến trình fixture trong box đang chạy. Marker của attempt cũ còn sau khi khởi động Worker mới. | PASS |
| Phục hồi | Lease đầu hết hạn tự nhiên. Submission tạo đúng một attempt mới. Worker tự thu hồi slot, chấm lại và gửi AC. | PASS |
| Dọn tài nguyên | Sau khi hoàn thành, không còn thư mục `slot-0` hay tiến trình fixture của UID 60000. Tệp khóa slot được giữ theo thiết kế. | PASS |

Cả hai phép thử giới hạn nằm trong một lần chấm. Fixture chỉ in
`PROCESS_LIMIT_OK` và `OPEN_FILE_LIMIT_OK` khi thỏa điều kiện tương ứng.
Bộ so sánh xác nhận cả hai dòng và Submission lưu kết quả PASS. Xem
[mã fixture](../../../backend/judging-service/src/test/resources/isolate-limits.c).

Trích kết quả từ lần chạy sau bản sửa. Cột của dòng đầu là trạng thái run,
verdict, điểm thô, kết quả test, CPU mili giây và bộ nhớ đỉnh byte.
Mỗi dòng phục hồi gồm số attempt, generation, trạng thái và mã lỗi.

```text
REAL_ISOLATE_RESOURCE_CASE
FINISHED|AC|100|PASS|11|7925760
WORKER_SIGKILL_PRESERVED_MARKER attempt=3d306670-8d93-47c4-a1c4-28b7ff774d6e
REAL_ISOLATE_RECOVERY_CASE
1|1|EXPIRED|LEASE_EXPIRED
2|2|FINISHED|
CLEAN_SLOT_NO_FIXTURE_PROCESS
```

## Hồi quy được sửa

Lượt trước bản sửa ghi hai lần `SYSTEM_ERROR / SANDBOX_UNAVAILABLE` khi
khởi động lại với slot cũ, rồi mới chấm thành công ở lần ba. Worker phân
biệt slot đang chờ đối soát và lỗi sandbox khi thực thi. Lượt sau bản sửa
giữ attempt đầu tới khi lease hết hạn và thành công ở attempt thứ hai.

Bằng chứng này áp dụng cho một Worker, một slot và runtime C trên VM thử.
Nghiệm thu cả bốn ngôn ngữ trên đường tích hợp và kiểm tra tải nhiều slot
cần lượt thử riêng.

## Hồi quy sau review PR #109

Ngày 31/12/2026, chạy nhánh fixture Python của `DockerFixtureIT` trên
Linux 6.8.0-155-generic, cgroup v2, Isolate 2.6 và runtime Python 3.12.3
đã ghim theo CC-76. Chương trình của hai ca stdin in `5`, thoát bình
thường và không đọc 256 KiB đầu vào.

| Ca | Kết quả |
|---|---|
| Đầu đọc đóng sớm, đáp án đúng | AC |
| Đầu đọc đóng sớm, đáp án sai | WA |
| `py_compile` báo IndentationError gắn với file nguồn | CE |
| `py_compile` báo TabError gắn với file nguồn | CE |
| Thiếu mô-đun trình biên dịch | SYSTEM_ERROR |

Slot thử được dọn và không còn tiến trình của UID thử. Bộ test Judging
chạy trên máy phát triển đạt 45/45, gồm bốn ca Docker, không skip.
Trên VM thử, lệnh `./mvnw -Dtest=DockerFixtureIT -Dcc77.isolateRoot=/opt/cc77 test`
chạy các bộ fixture runtime qua Isolate, trong đó nhánh Python bao gồm
năm ca hồi quy trên.
