# CC-68 — Kiểm thử vòng đời lần chấm

Đối chiếu [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888),
[D22 §4, §7](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903)
và [D23](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291014).

## Database và broker thử nghiệm

Dùng PostgreSQL 16 và RabbitMQ 3.13.7 riêng, JDK 21. Trong từng module chạy
`mvnw.cmd -DfailIfNoTests=true verify`. Đặt SPRING_DATASOURCE_URL,
SPRING_DATASOURCE_USERNAME và SPRING_DATASOURCE_PASSWORD theo DB thử của
module. Dùng submission_test và judging_test riêng. Flyway Submission V7
thay thế hai script thử nghiệm cũ, không chạy chồng lên schema thử cũ.
Judging V1–V2 thuộc DB riêng. V8 của Submission lưu khóa claim và tạo view
`judging_reconciliation`. V9 kết thúc run đầu đang chờ thiếu danh sách test
bằng `SYSTEM_ERROR` nếu chưa có kết quả, chưa chọn attempt và không còn
attempt đang chạy. Tra `judging_run.delivery_failure_code = 'MISSING_TEST_MANIFEST'`
để xác định biên nhận cần chấm lại. Dùng luồng chấm lại đã duyệt với cấu hình
mới đã xác minh và danh sách test đã ghim. Giữ nguyên snapshot cũ.
Theo dõi `judging.queued.missing.manifest` cho các run còn phải đối soát.

JudgingRelayTests dùng DB postgres của instance thử tại 127.0.0.1 cổng
56468, user postgres. Áp dụng lần lượt V1 đến V9 của Submission trên DB
trống này. Chỉ đặt CC68_FIXTURE_PASSWORD cho instance cách ly. Dùng RabbitMQ
thử tại 127.0.0.1 cổng 56768. Test tạo rồi xóa queue ngẫu nhiên và rollback
dữ liệu. Biến này cũng bật kiểm tra DLQ trong Judging. JudgingDeliveryTests
cần URL localhost hoặc 127.0.0.1 trỏ đến judging_test.

## Kiểm tra tích hợp với Worker thử

JudgingIntegrationTests dùng HTTPS loopback, Auth CC-165 cổng 58181,
Problem 58183 và Submission 58184. Cấp truststore thử qua
EUREKA_CLIENT_TLS_TRUST_STORE và EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD.
Dùng cấu hình discovery thử tương ứng và một Worker đã đăng ký ở Auth,
đặt JUDGING_WORKER_ID và JUDGING_WORKER_SECRET tại Judging.

Dùng psql sau khi Flyway đã chạy. Chạy problem-fixture.sql một lần
trên problem_test trống và submission-fixture.sql trên submission_test
cho mỗi lượt. Lấy UUID cuối cùng làm CC68_FIXTURE_RUN. Hai script tạo
dữ liệu giả trực tiếp để kiểm tra từ bước nhận event, bỏ qua bước nộp bài
và xác minh runtime. Không dùng với dữ liệu vận hành.

Dùng DB thử với một suite đã publish, một test bắt buộc, source giả
`int main(){}` và một run QUEUED mới cho mỗi lượt. Đặt CC68_FIXTURE_RUN
bằng UUID dùng chung cho run, receipt và config của fixture. Dùng
SPRING_DATASOURCE_URL trỏ đến judging_test tại 127.0.0.1. Test phát hai
bản giao cùng ID trên queue cc68.fixture.requests, dùng Worker thử thay
sandbox, đọc source và test, ghi kết quả rồi gửi lại. Test làm thay đổi
run và inbox. Khi thiếu biến môi trường, kiểm tra số ca bị bỏ qua.

## Bật theo thành phần

Submission dùng judging.relay.enabled và judging.recovery.enabled.
Judging dùng judging.consumer.enabled khi có bean JudgingDelivery.Worker
của CC-77 và credential riêng. Queue mặc định judging.requests.v1,
DLQ judging.quarantine.v1. Bật consumer trước relay. Không dùng Worker
thử cho cấu hình vận hành. CC-77 cần xử lý lặp theo attemptId, kiểm lease
và dọn job khi hết hạn.

Theo dõi judging.queued.stale, judging.outbox.exhausted và
judging.outbox.oldest.seconds. Với bản giao cách ly, tra judging_quarantine
theo event_id và fingerprint. Sau khi xử lý nguyên nhân, chỉ đặt lại
failures và due cho thông báo chưa phát hoặc bản giao QUARANTINED được
phép thử lại, giữ nguyên event_id và claim_id, chuyển bản giao đó về
PENDING. Không xóa dấu đã xử lý. Nếu thay đổi nội dung phải phát sự kiện
mới từ nguồn. Không đưa mã nguồn, JWT hay dữ liệu test vào DLQ.
