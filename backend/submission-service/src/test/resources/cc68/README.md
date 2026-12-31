# Kiểm thử CC-68 với PR 95

Áp dụng cho [CC-68](https://haixuan.atlassian.net/browse/CC-68) và
[CC-67 tại aff47a8](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/95).
Hai tệp SQL chỉ dùng trên DB thử. Chưa cấp số migration trước khi CC-67 ổn định.
Đối chiếu [D22 §4, §7](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903)
và [D26 G02](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904).

1. Dùng PostgreSQL 16 trống tại 127.0.0.1 cổng 56468, DB và user postgres,
   mật khẩu thử riêng qua biến CC68_FIXTURE_PASSWORD. Dùng RabbitMQ 3.13.7
   riêng tại 127.0.0.1 cổng 56768 với cấu hình mặc định của image local.
2. Áp dụng SQL V1 đến V5 từ PR 95, rồi after-cc67.sql và attempts.sql theo thứ tự.
3. Trong submission-service chạy `mvnw.cmd -DfailIfNoTests=true verify`.
   Thiếu biến mật khẩu sẽ bỏ qua JudgingRelayTests. Test rollback dữ liệu,
   tạo và xóa queue ngẫu nhiên. Chỉ chạy trên DB và broker dùng riêng cho test.
4. Chạy cùng lệnh tại judging-service để kiểm tra fixture events-v1 và ACK bằng mock.

Relay mặc định tắt. Khi thử cần judging.relay.enabled, judging.relay.queue,
publisher-confirm-type correlated và publisher-returns bật. Dùng exchange mặc định
với tên queue làm routing key. Sáu lỗi liên tiếp giữ hàng chưa phát để đối soát.
Consumer mặc định tắt. Chỉ bật judging.consumer.enabled khi đã có
judging.consumer.queue và adapter Delivery xác thực Worker, xác nhận claim
hoặc lưu việc retry, cách ly bền vững trước ACK.

Các hàm SQL mô phỏng giao dịch claim và phục hồi khi hết hạn. p_budget tính
bằng giây do Submission xác định. Claim lặp trả bản ghi cũ, không gia hạn.
Chưa nối API, kết quả từng test, xử lý đua hủy rejudge
hoặc luồng đối soát Lab. Test thay mốc thời gian để kiểm tra backoff,
chưa đo thời gian phục hồi thực tế.

## Phục hồi và giám sát

Chỉ bật `judging.recovery.enabled=true` sau khi cài SQL thử. Cần truyền
`judging.recovery.stale-seconds` dương. Test dùng 60 giây để kiểm tra cảnh báo.
Scheduler quét tối đa 50 attempt hết hạn mỗi lượt, mặc định cách nhau 1 giây.
Test gọi trực tiếp scan, chưa đo lịch chạy nền. Run đã phát nhưng chưa claim
chỉ tăng chỉ số `judging.queued.stale`, tránh phát thêm khi broker tồn đọng.
Theo dõi thêm `judging.outbox.exhausted` và `judging.outbox.oldest.seconds`.

Giữ CC68_FIXTURE_PASSWORD khi chạy Judging để thử DLQ mất route rồi tạo lại.
JudgingQuarantine chỉ phát ID cách ly và mã lỗi. Theo D22 §4, cần nơi lưu
bền vững thuộc consumer trước khi ACK. Chưa có adapter lưu, phát lại tự động
hay quyền truy cập DB riêng cho Judging. Không dùng DB Submission thay thế.
