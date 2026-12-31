# Submission Service

[CC-67](https://haixuan.atlassian.net/browse/CC-67) triển khai Q1-A đến Q7-A theo quyết định của chủ đề tài. Jira dùng nhãn Judging. Theo [D20 §4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675), Submission sở hữu biên nhận, cấu hình được ghim, mã nguồn đã nộp, lần chấm và phiên bản kết quả. Worker thực thi chương trình. Learning sở hữu bảng điểm.

## Cấu hình và kiểm thử

Dùng JDK 21 và PostgreSQL thử tách biệt. Thiết lập `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` trỏ đến DB rỗng dành riêng cho kiểm thử. Chạy `mvnw.cmd -DfailIfNoTests=true verify` trong module. Bộ kiểm thử ghi dữ liệu giả. Flyway core và adapter PostgreSQL dùng phiên bản do Spring Boot quản lý như Problem. V1 tạo schema, V2 lưu định danh giao kết quả và thao tác Lab, V3 chặn sửa trực tiếp mã nguồn, cấu hình và lần chấm đã kết thúc. Không phát sinh dịch vụ trả phí.

Khi chạy qua Gateway, cấu hình cùng một giá trị `IDENTITY_SUBMISSION_SECRET` riêng cho Auth và Submission, ít nhất 32 ký tự và khác các workload khác. Dùng truststore peer theo cấu hình Discovery. Không ghi khóa vào repository. Thiếu cấu hình danh tính hoặc lỗi xác minh thì không tiếp nhận yêu cầu. Auth cấp quyền kiểm phiên `session:inspect` riêng với quyền lấy cấu hình và quyền gọi Learning.

## API

- [OpenAPI người học](../contracts/http/v1/public.openapi.json) mô tả nộp, danh sách, chi tiết và kết quả theo phiên bản. Khi gửi lại, giữ nguyên khóa cùng nội dung. Thay nội dung với khóa cũ nhận 409. Khi nhận OPERATION_IN_PROGRESS hãy thử lại cùng khóa. Hai lần nộp chủ động dùng hai khóa.
- [OpenAPI quản trị](../contracts/http/v1/rejudges.openapi.json) yêu cầu phiên ADMIN. Gửi đúng một trong hai trường `receiptIds` và `sourceConfigId`, kèm cấu hình đích, lý do và khóa gửi lại. Nếu đổi bộ test phải dùng `sourceConfigId` để chọn mọi biên nhận đang dùng cấu hình đó. Với nhiều cấu hình hoặc runtime, tạo một đợt cho từng cặp nguồn và đích. Nếu còn lượt đang chấm, xử lý SOURCE_NOT_READY trước khi thử lại. Mở bản so sánh trước khi áp dụng. Nếu thành phần tập hoặc phiên bản hiệu lực thay đổi, STALE_PREVIEW yêu cầu lập đợt mới. Hủy giữ kết quả hiệu lực cũ.
- Lịch sử sắp theo thời gian nhận và số thứ tự giảm dần. Cursor gắn người dùng và bộ lọc, hết hạn sau 15 phút theo cấu hình thử tại migration. Danh sách đọc trạng thái hiện hành từng trang. Chi tiết chỉ trả mã của chủ bài và chẩn đoán trong danh sách cho phép.
- Điểm PARTIAL dùng DECIMAL128 để biểu diễn. Khi đối soát, dùng tử số và mẫu số trong `grade_source` để so sánh chéo. Thứ tự phá hòa là thời điểm máy chủ ghi nhận rồi số sequence tại lệnh INSERT. Có thể khuyết số khi rollback. Dữ liệu của các lần nộp không được ghép nhóm.

## Hợp đồng tích hợp cần kiểm chứng

Căn cứ [D21 §3–4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888), [D22 §5](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903) và [D36 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8258262). Các đường gọi sau mô tả phía tiêu thụ ở CC-67. Chưa xác nhận bên cung cấp chạy thật. Kiểu dữ liệu nằm trong [Submission.java](src/main/java/com/codechallenge/submission/submission_service/submission/Submission.java) và [Peers.java](src/main/java/com/codechallenge/submission/submission_service/submission/Peers.java).

| Bên phối hợp | Hợp đồng phía Submission |
| --- | --- |
| Problem | POST `/internal/v1/problem/submission-configs/resolve` với `submission:config`. CC-164 trả metadata, không trả runtime hoặc test ẩn. PRACTICE dùng bản hiện hành, LAB và REJUDGE truyền đúng phiên bản bộ test. |
| Learning | PUT `/internal/v1/learning/lab-items/{item}/admissions/{op}` với scope `submission:admission`. Ràng buộc admission với người, nội dung, bài và phiên bản quyền, hạn. Trả lại cùng quyết định khi retry cùng operation. |
| Learning | PUT `/internal/v1/learning/labs/{labId}/grade-operations/{operationId}` với `affectedReceiptIds` và `inputFingerprint`, chấp nhận ID được giữ trước. Phải xác nhận PENDING trước khi lưu thay đổi. Timeout dùng lại operation đã lưu. Dấu chờ không giữ chỗ trước hạn. Lượt luyện muộn giữ biên nhận và kết thúc thao tác tính điểm ở CANCELED_FINAL. Trước khi thay kết quả đã áp dụng, gửi lại PUT của thao tác trước và yêu cầu RESOLVED. |
| CC-68 | Claim và quản lý lease trên judging_attempt, kiểm worker và bộ test trước khi gọi Results.finish. Ghi chi tiết từng test trong giao dịch của consumer. Lần ghi đầu yêu cầu lease còn hạn. Gửi lại đúng operationId, worker, attempt, generation và nội dung đã lưu được xác nhận kể cả khi lease hết hạn. Outbox giữ tham chiếu cho publisher dựng sự kiện v1, không chứa mã nguồn. Cần kiểm giao lặp và phục hồi qua RabbitMQ. |
| CC-142 | Dùng dữ liệu nguồn theo Lab và sourceSeq để đối soát. SubmissionStore.best là phép chọn tham chiếu cho AC-Q2. Learning dựng bản điểm, duyệt và công bố. View thuộc DB Submission, không cấp truy cập DB chéo service. |

## Learning đọc nguồn điểm

[Hợp đồng đọc nội bộ](../contracts/http/v1/grade-source.openapi.json) dùng danh tính learning-service. Auth và Learning cần cấu hình cùng một IDENTITY_LEARNING_SECRET riêng, ít nhất 32 ký tự. Learning lấy token client_credentials với scope `grade-source:read` tại Auth. Submission kiểm chữ ký từ JWKS, issuer, thời hạn, subject, audience và scope. Dependency spring-security-oauth2-jose do Spring Boot quản lý dùng để kiểm JWT dịch vụ theo mẫu User. Không mở hai đường này trên Gateway.

1. Theo [D22 §5.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903), gọi GET `/internal/v1/submission/labs/{labId}/grade-source-operations/{operationId}`. Khi APPLIED, lấy sourceSeq cùng các bộ receiptId, judgingRunId và resultVersion. REGISTERING, PENDING, 404 hoặc timeout giữ dấu chờ.
2. Gọi GET `/internal/v1/submission/labs/{labId}/grade-source`. Trang tiếp theo gửi đúng snapshotId và cursor lấy từ nextCursor. V4 lưu ảnh chụp theo Lab và sourceSeq, V5 gắn cursor với từng ảnh. Mốc 15 phút là cấu hình thử. Khi ảnh hết hạn, bỏ các trang cũ và đọc lại từ đầu.
3. Learning chỉ đối soát APPLIED khi ảnh có mốc ít nhất bằng mốc thao tác và chứa đủ bằng chứng đã áp dụng. Với CANCELED_FINAL, vẫn kiểm tra biến động như lượt nộp muộn trước khi gỡ dấu chờ. Submission không thay đổi phê duyệt hay công bố điểm.

Kiểm thử cục bộ dùng PostgreSQL thật, mô phỏng Peers và bộ giải mã JWT trong ca HTTP. Chưa xác nhận luồng qua Gateway, cấp permit thật, truyền token giữa các dịch vụ, thực thi mã, phát queue hoặc công bố điểm. Các đường gọi Problem và Learning cần đối chiếu với phía cung cấp.

### Tích hợp CC-164 và D21

`gradingConfigId` gắn phiên bản đề với bộ test. Submission chọn đúng một profile đang hoạt động theo ngôn ngữ, bộ test, comparator và gradingConfigId. Cấu hình từ nguồn tin cậy qua Spring `judging.profiles` theo record Profile trong Submission.java. Dùng digest và toolchain khóa bởi CC-76, argv, engineRevision, mốc verifiedAt và các ngưỡng đã xác minh theo D23. Không có profile mặc định. Thiếu bằng chứng, khác giới hạn hoặc trùng profile thì dừng tiếp nhận. Khi chấm lại, `evaluationConfigId` chỉ đích danh configId của profile đã ghim. Không đổi nội dung cùng ID.

Permit dùng operationId trong path và body, inputFingerprint và token ủy quyền của CC-63. Bổ sung labItemVersionId, allowLate và scoring cùng các trường Admission của D21 theo Q22. Thiếu ủy quyền thì dừng, không chuyển sang token thuần workload. Chờ Learning CC-141/142 kiểm chứng thật.

Dùng POST `/api/v1/admin/rejudge-batches`, GET theo batchId rồi POST `/decisions` trên batch với If-Match từ ETag, Idempotency-Key, decision và reason. V6 lưu bằng chứng chống lặp quyết định. Không sửa V1–V5.
