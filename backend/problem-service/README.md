# Tra cứu và quản trị đề bài

[CC-64](https://haixuan.atlassian.net/browse/CC-64) · FR-03, FR-04, NFR-01 · [D20 §4.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · [OpenAPI](../contracts/http/v1/public.openapi.json)

## Chạy trong môi trường thử

Theo [cấu hình backend chung](../README.md#khởi-động-từ-intellij), dùng PostgreSQL UTF-8 có ICU. Chuẩn bị schema `problem_v1` thuộc role Problem trước khi Flyway chạy. Giữ `IDENTITY_PROBLEM_SECRET` đồng bộ với Auth. Cấp `PROBLEM_CURSOR_SECRET` độc lập cho Problem, ít nhất 32 ký tự và đồng nhất giữa các replica. Đổi khóa làm mất hiệu lực cursor cũ. Gateway chỉ mở hai GET của danh mục, định tuyến qua Eureka.

## Quyết định CC-64

- Q1. Chi tiết luôn trả `limits.timeLimitMs` và `limits.memoryLimitMiB`. Client dùng schema đóng 1.0.0 phải cập nhật trước khi nhận response mới.
- Q2, Q5. Category ánh xạ thành topic. Mỗi phiên bản có nhiều topic và tag. Tìm chuỗi con theo tiêu đề, tên topic hoặc tag, bỏ dấu tiếng Việt và gom khoảng trắng. Ký tự % và _ có nghĩa đen.
- Q3. User sở hữu tiến độ. `ProgressReader` cần ảnh chụp đầy đủ đúng người trước khi lọc và phân trang. Solved ưu tiên hơn Attempted. Khi chưa có provider CC-69, request đã xác thực có `myStatus` nhận 503. Khách nhận 401. Không tổng hợp từ dữ liệu chấm tại Problem.
- Q4. Khách chỉ xem bản hiện hành công khai. `VersionAccess` phải xác nhận lại đúng người, đề và phiên bản cho quyền lớp hoặc lịch sử. Khi chưa có nguồn xác nhận, trả 404. Bản chưa công bố không được cấp qua đường này.
- Q6. Mặc định theo thời điểm công bố giảm dần, khóa phụ là ID tăng dần. Cursor gắn người gọi, bộ lọc, sort và limit. Đọc lại quyền tại mỗi trang. Dữ liệu có thể thay đổi giữa hai lần đọc.
- Q7, Q8. CC-66 phải chép cặp mẫu được công khai từ bộ test đã khóa vào `public_example` trước khi công bố trong cùng giao dịch. Giữ ID bộ test để truy vết. V3 đối chiếu phiên bản đề và bộ test tại thời điểm xuất bản, giữ dữ liệu mẫu cũ của V2. Không ghi test ẩn vào bảng mẫu. Đặt `published_at` sau khi gắn nhãn và ví dụ, rồi chuyển con trỏ hiện hành. Trigger chặn sửa hoặc xóa dữ liệu đã công bố.

## Quản trị · CC-66

[CC-66](https://haixuan.atlassian.net/browse/CC-66) · [D13 FR-10](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093974) · [D20 §4.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) · [D26 G02/G07](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904)

Đọc [hợp đồng quản trị](../contracts/http/v1/admin.openapi.json) và [hợp đồng nội bộ](../contracts/http/v1/internal.openapi.json). Gateway chỉ thêm hai nhánh quản trị Problem và bộ test. Gọi nội bộ qua TLS, không qua route công khai.

### Luồng biên tập

1. Tạo đề hoặc nháp mới với nội dung đầy đủ. Giữ `problemId`, `problemVersionId` và ETag. Mỗi đề có một nháp. Bản đang công khai vẫn phục vụ cho đến khi xuất bản bản mới. ID sinh bởi service cũng dùng làm slug ban đầu.
2. Gửi `Idempotency-Key` khác nhau cho từng POST. Khi thử lại cùng thao tác, giữ nguyên khóa và nội dung. Dùng `If-Match` khi sửa, xóa nháp, xác minh, kích hoạt, công bố hoặc đổi trạng thái. PATCH nhận đủ trường của `ProblemDraftInput`. Bộ nhớ nhận byte chia hết cho 1.048.576. NUMERIC yêu cầu hai sai số thập phân dạng chuỗi và các vị trí token tính từ 1.
3. Gửi cả mảng `cases` và lý do để tạo bộ test mới. Mảng tối đa 100 phần tử, mỗi trường input và đáp án tối đa 1 MiB UTF-8, tổng hai trường không quá 32 MiB mỗi bộ. Mẫu công khai giới hạn 16.000 ký tự mỗi trường. Cho phép chuỗi rỗng, phải có trường đáp án.
4. Gọi `verifications` trên bộ test có SAMPLE, HIDDEN và ít nhất một test bắt buộc. Judging cần xác minh bằng lời giải tham chiếu và trả bằng chứng khớp phiên bản. Chọn bộ VERIFIED bằng `activations`, rồi gọi `publications` trên bản nháp. Khi sửa nháp, các bộ cũ vẫn truy vết được nhưng không còn đủ điều kiện kích hoạt.
5. Với bản đã công bố, chỉ kích hoạt bộ mới cùng phiên bản khi mẫu công khai giữ nguyên. Thay mẫu, comparator hoặc giới hạn cần tạo phiên bản đề mới. Bộ cũ vẫn phục vụ lượt chấm có lease hợp lệ. HIDDEN có thể khôi phục, ARCHIVED là trạng thái cuối. Không xóa vật lý bộ đã xác minh.

### Nâng cấp V2 khi có nhiều bản nháp (CC-66)

Chạy Flyway với cả thư mục `db/migration`, gồm `beforeEachMigrate.sql` và `afterEachMigrate.sql`. Không chạy V3 riêng bằng psql. Giữ giao dịch PostgreSQL mặc định và dừng ghi trong khi nâng cấp vì bước này khóa các bảng đề, phiên bản, chủ đề, nhãn và ví dụ liên quan.

Khi V2 đã thành công và V3 chưa chạy, mỗi đề giữ bản chưa công bố có `version_no` lớn nhất làm `DRAFT`. Callback trước V3 tạm tách các bản nháp cũ cùng liên kết và ví dụ. Callback sau V3 đưa lại nguyên dữ liệu, ghi trạng thái `ARCHIVED` với comparator lịch sử của V3, giữ nguyên `published_at` và con trỏ công khai. Hai bước nằm trong cùng giao dịch với V3. Nếu lỗi, kiểm tra rollback và xử lý nguyên nhân trước khi thử lại.

DB đã ở V3 hoặc V4 giữ checksum cũ, không cần `repair`. Kiểm tra bằng `ManagementTests.upgradeKeepsOnlyNewestDraftPerProblemAndPreservesLegacyVersions` trên DB thử riêng.

### Quyết định Q20–Q24 và nâng cấp V4

- Q20. Khi bản hiện hành bị lưu trữ, đề gốc chuyển ARCHIVED và không nhận phiên bản mới. Lưu trữ một phiên bản cũ không đổi con trỏ hiện hành.
- Q21–Q22. DELETE xóa nháp chưa xác minh. Nếu đây là bản cuối của đề chưa công bố, xóa cả đề và grant liên quan. Với nháp đã có lịch sử xác minh, DELETE trả 204 và giữ bản CANCELLED, giải phóng chỗ cho nháp mới. Không cho xuất bản bản đã hủy.
- Q23. Xác minh cần quyền quản lý test. Kích hoạt cần thêm quyền xuất bản. Xác minh ghi nhận yêu cầu trong DB, gọi Judging bên ngoài transaction, sau đó kiểm lại phiên, quyền, ETag và chủ yêu cầu trước khi ghi bằng chứng. Cùng khóa đang xử lý trả 409 OPERATION_IN_PROGRESS. Sau 2 phút, lần thử mới có thể tiếp nhận yêu cầu bỏ dở. Kết quả đã hoàn thành được giữ để replay. Chưa tự xóa khi chính sách retention chưa được duyệt.
- Q24. Auth quyết định role hiện hành. Chủ DB Problem áp dụng quyết định cấp quyền đã duyệt bằng hàm `problem_v1.set_problem_editor(actor, problem, user, access, tests, publish, reason)`. Hai ID người dùng là UUID đã xác minh. `access=true` thêm hoặc thay quyền trên một đề, `access=false` thu hồi. Hàm ghi audit cùng giao dịch và không cấp EXECUTE cho PUBLIC. Không mở route cấp quyền, không tự gán quyền cho dữ liệu cũ.
- V4 giữ mẫu V2 không có bộ test lịch sử, áp dụng khóa ngoại ghép cho mẫu mới. Comparator V3 thiếu thông tin hiện thực được đánh dấu `legacy-unrecorded`. Tham chiếu `D08-D6-v1-<mode>` của bản mới là mã quy tắc cần đối chiếu với CC-77, chưa phải bằng chứng phiên bản thực thi đã chạy. Không suy ra cấu hình cũ từ kết quả mới.
- Giới hạn HTTP áp dụng trên JSON đã mã hóa. Gateway kiểm Content-Length tối đa 40 MiB. Problem giới hạn cả luồng không có Content-Length ở 40 MiB cho bộ test và 1 MiB cho thao tác khác. Dữ liệu sau giải mã tiếp tục chịu giới hạn Q17. Nếu tệp chứa nhiều ký tự escape, kích thước JSON có thể chạm giới hạn HTTP trước.

### Phân quyền và phụ thuộc

Tên role và scope dưới đây là quy ước phía Problem để tích hợp. Cần đối chiếu với Auth và các consumer khi nghiệm thu G07. Không tạo grant mặc định cho tài khoản hiện có.

- Auth introspection cần trả `ADMIN` và `CONTENT_EDITOR`. Quản lý test cần thêm `CONTENT_TESTS`, xuất bản cần `CONTENT_PUBLISH`, kích hoạt cần cả hai. Bảng `problem_editor` giới hạn theo đề. Người tạo nhận quyền trên đề trong phạm vi role đang có. Bài cũ cần được cấp quyền rõ ràng. Quyền được đọc lại khi gửi lặp.
- [D25 §3.3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) yêu cầu JWT workload. Dùng `spring-security-oauth2-jose` theo BOM như User Service để xác minh JWKS, issuer, audience, hạn, subject, scope và workerId. Thư viện Spring Security dùng Apache 2.0, không thêm dịch vụ hay chi phí. Gỡ dependency cần thay bộ xác minh trước, không được bỏ kiểm tra chữ ký.
- Judging gọi Problem bằng token có subject `judging-service`, audience `problem-service`, scope `test-suite:read` và claim `workerId`. Problem dùng client credentials lấy scope `lease:inspect` hoặc `test-suite:verify` cho từng cuộc gọi. Auth tại caeda3b chỉ cấp `session:inspect` qua luồng này. Khi chưa có scope hoặc provider, không cấp test hay xác nhận VERIFIED. Không dùng token tự cấp.
- CC-66 không chạy mã trong Problem. Các test cô lập thay thế Auth, Submission và Judging. Cần kiểm chứng riêng trên TLS với hợp đồng cấp token, lease và xác minh thật trước khi nghiệm thu. Không thay đổi CC-67/68/76/77, giao diện CC-72 hoặc điểm Lab.

## Kiểm tra

### Hồi quy HTTPS cho Worker (CC-66 AC3)

Từ gốc repo, chạy `npm ci --prefix .github/tooling --ignore-scripts` và đóng gói Auth, Problem, API Gateway từ cùng checkout bằng Maven Wrapper của từng module. Chạy `python backend/problem-service/test_worker_https.py`. Cần Docker với PostgreSQL 16, JDK 21, Node 24+ và Python 3.11+ có `cryptography` (đã thử 49.0.0). Thư viện này chỉ dùng trong kiểm thử để tạo chứng thư tạm và kiểm chữ ký JWT qua JWKS, không thêm dependency ứng dụng.

Script chạy ba JAR trên loopback với định tuyến dịch vụ tĩnh thay Eureka, credential giả riêng từng Worker và PostgreSQL tạm. Auth cấp token qua HTTPS. Problem kiểm JWT và gọi Submission mô phỏng theo OpenAPI nội bộ. Script đối chiếu schema, quyền, lease, lỗi phụ thuộc, đường Gateway và dấu dữ liệu giả trong log. Không dùng file env của ứng dụng.

Bộ test đã công bố được dựng trực tiếp trong DB thử. Client thử đóng vai Worker. Ca này chưa kiểm chứng claim lease thật, xác minh lời giải tham chiếu, thực thi sandbox hoặc chấm lại với CC-67/68/76/77.

### Kiểm tra module

Lệnh `python infrastructure/docker/platform/platform_stack.py build` tự tạo DB thử riêng cho Problem và kiểm tra báo cáo CatalogTests. Khi chạy riêng module, chỉ dùng DB giả loopback tên `problem_test` hoặc `service_test`. Đặt `SPRING_DATASOURCE_URL` dạng `jdbc:postgresql://127.0.0.1:PORT/problem_test`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` và `EUREKA_CLIENT_ENABLED=false`. Từ module chạy `mvnw.cmd -B -ntp -DfailIfNoTests=true verify`. Kiểm tra báo cáo CatalogTests vì các ca DB bị bỏ qua nếu URL sai phạm vi. Mỗi lần chạy tạo schema ngẫu nhiên trong DB dùng một lần.

AC1 kiểm tra phối hợp lọc, thứ tự, cursor và trạng thái giả. AC2 kiểm tra quyền bị thu hồi, bản nháp, sai phiên bản và trường nội bộ. AC3 kiểm tra ví dụ theo thứ tự, ngôn ngữ, giới hạn và phiên bản. MockMvc dùng biên định danh và tiến độ giả. Kiểm tra riêng HTTPS và tích hợp nguồn thật trước nghiệm thu.

Dùng Flyway Core và module PostgreSQL theo BOM Spring Boot giống User Service để quản lý phiên bản SQL. [Flyway OSS của Redgate](https://github.com/flyway/flyway) dùng Apache-2.0 cho các module nguồn mở này, không cần dịch vụ trả phí. Khi thay công cụ phải lưu lịch sử migration và kiểm thử phục hồi trước khi bỏ dependency. Không chạy clean trên DB dùng chung.
