# Coding Standards v1.0

[Confluence v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7669411) · [CC-161](https://haixuan.atlassian.net/browse/CC-161) · [CC-43](https://haixuan.atlassian.net/browse/CC-43) · NFR-07 · MVP 1.0 · 28/12/2026

Hải Nguyễn Xuân duyệt Q01–Q13 phương án A của Draft 0.1. Áp dụng từ E07 cho mã mới và phần sửa đổi. [PR #37](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/37) bàn giao cấu hình, hướng dẫn và bằng chứng. Việc duyệt tiêu chuẩn độc lập với nghiệm thu PR.

## 1. Quy tắc áp dụng

### Q01-A · Package Java theo nghiệp vụ

Giữ package gốc từng service. Gom mã mới theo nghiệp vụ như session hoặc registration. Tách api, application, domain, persistence bên trong khi có trách nhiệm thật.

CC-57 thử với session. Controller chỉ đổi dữ liệu HTTP, use case điều phối, repository giới hạn theo chủ sở hữu. Không tạo lớp rỗng.

### Q02-A · Cần bao nhiêu lớp trừu tượng

Dùng lớp cụ thể và constructor injection. Tạo interface tại biên thay thế được như đồng hồ, nhà cung cấp, broker. Chia sẻ schema và fixture, không chia sẻ entity.

PR phải nêu tác dụng của abstraction mới. Cấm import mã nội bộ service khác.

### Q03-A · DTO và mapping dùng gì

Dùng record cho DTO bất biến phù hợp, chọn trường công khai rõ ràng. Mapping đơn giản viết tay. Cho phép MapStruct khi lặp nhiều và đã cấu hình. Loại bí mật khỏi toString.

Test JSON đầu ra theo schema, kiểm tra thiếu trường bắt buộc và lộ trường nhạy cảm. Không trả entity.

### Q04-A · Quản lý thay đổi DB thế nào

Thử Flyway với SQL có phiên bản theo từng chủ DB, một công cụ cho mỗi schema. Không sửa migration đã áp dụng. Tách thay đổi phá tương thích thành thêm, chuyển dữ liệu, loại bỏ.

CC-57 thử trên PostgreSQL sạch và bản cũ có dữ liệu giả. Kiểm tra chạy lại, rollback giao dịch và phục hồi. Chưa thêm dependency trước khi thử tương thích.

### Q05-A · Frontend dùng JS hay TypeScript

Giữ JS và react-scripts trong E07, thêm JSDoc ở biên API. Đánh giá TypeScript và công cụ build trong quyết định riêng trước khi mở rộng nhiều màn hình.

Không trộn hai toolchain trong PR layout. Kiểm sai dữ liệu lúc chạy dù chọn ngôn ngữ nào.

### Q06-A · Tổ chức React thế nào

Giữ pages, layouts, components. Đưa logic mới vào `features/<nghiệp vụ>/{api,hooks,components}` khi cần. Trang kết hợp feature. Mã chung không import trang.

CC-58 dùng layout chung và trang mỏng. Feature không import sâu feature khác. Chỉ đưa thành phần dùng lại thật vào thư mục chung.

### Q07-A · Quản lý state và HTTP thế nào

State cục bộ cho form, URL cho bộ lọc chia sẻ, Context cho phiên và cấu hình chung. Dùng fetch qua client mỏng, hủy request cũ. Không sao chép dữ liệu suy ra vào state.

Đánh giá lại khi có nhiều consumer cần đồng bộ. Test đổi bộ lọc nhanh, đăng xuất, đổi tài khoản và lỗi mạng. Không lưu bí mật vào URL.

### Q08-A · Đặt tên và định dạng ra sao

Tên mã tiếng Anh. Java dùng PascalCase cho kiểu, lowerCamelCase cho hàm và biến, UPPER_SNAKE_CASE cho hằng. React dùng PascalCase cho component, useX cho hook. SQL mới dùng snake_case. UTF-8, LF, cuối tệp có newline. Java 4 dấu cách, JS/JSON/YAML 2.

Ưu tiên tên wire đã chốt như problemId. Không đổi tên DB hoặc package hàng loạt. Tôn trọng ngoại lệ cú pháp, .gitattributes và tệp sinh tự động.

### Q09-A · Chọn công cụ nào

Thử Spotless Maven với Palantir Java Format và Checkstyle cho lỗi cấu trúc. Frontend dùng Prettier và ESLint tương thích react-scripts. EditorConfig thống nhất IDE. Khóa phiên bản sau thử nghiệm.

Thử trên JDK 21 và frontend lockfile. Một công cụ chịu trách nhiệm từng lỗi. Loại mã sinh, build và vendor. Không dùng dịch vụ trả phí.

### Q10-A · Áp dụng cho mã cũ đến đâu

Chặn vi phạm mới trên tệp thay đổi, lập danh sách nợ cũ có chủ xử lý. Chạy test toàn thành phần bị ảnh hưởng. Lỗi quyền, lộ dữ liệu hoặc sai hợp đồng phải xử lý ngay trong luồng liên quan.

Dùng PR riêng cho cải tổ diện rộng. So với merge-base, xử lý cả rename, xóa và thay đổi cấu hình chung. Không thu hẹp kiểm tra bắt buộc của D30.

### Q11-A · Kiểm thử tối thiểu là gì

Chọn test theo nguy cơ và AC. Unit cho quy tắc, integration cho DB/quyền, contract cho API/event, React Testing Library cho hành vi. Mỗi lỗi sửa có ca tái hiện khi khả thi.

Thu số đo trước khi chốt ngưỡng. Test lớp A và B, quyền bị thu hồi, gửi lặp, lỗi phụ thuộc khi liên quan. Không chấp nhận zero test ở job cần test.

### Q12-A · Quản lý dependency và log thế nào

Dùng BOM hoặc lockfile sẵn có. PR thêm thư viện ghi nhu cầu, giấy phép, bảo trì, chi phí và cách gỡ. Dùng log có cấu trúc với traceId, operation, outcome, duration và ID được phép theo CC-102.

Kiểm log bằng dữ liệu giả có dấu nhận biết. Không ghi token, cookie, mã nộp, đề ẩn, hội thoại thô. Không dùng ID từng yêu cầu làm nhãn metric.

### Q13-A · AI Agent và Reviewer tuân thủ thế nào

AGENTS.md gốc quy định phạm vi và quy trình. backend/AGENTS.md và frontend/AGENTS.md chỉ ghi phần riêng. Review theo bằng chứng, phân loại PASS, FAIL, BLOCKED.

Chạy thử cùng một thay đổi mẫu ở hai phạm vi. Không tự đổi baseline, approve hay merge chỉ vì có hướng dẫn trong repo. Giữ nguyên automation hiện tại.

## 2. Ví dụ triển khai

### Backend · Thu hồi một phiên

Ví dụ thiết kế cho CC-57. Theo hợp đồng, DELETE /api/v1/auth/sessions/{sessionId} đi qua Gateway. Lấy danh tính từ ngữ cảnh đã xác minh. Không nhận chủ tài khoản từ body. Kiểm tra schema, quyền hiện hành và chủ phiên tại Auth. Phân biệt lỗi cú pháp 400 với vi phạm nghiệp vụ 422 theo từng operation.

```text
session/api/SessionController      → nhận sessionId và principal
session/application/RevokeSession  → điều phối giao dịch tại Auth
session/persistence/SessionRepository → tìm theo ownerId và sessionId

Mã giả cho giao dịch
  xác minh người gọi và quyền thao tác còn hiệu lực
  tìm phiên theo chủ sở hữu, khóa hoặc kiểm phiên bản khi ghi
  nếu không thấy, trả lỗi đã quy định cho thao tác
  đánh dấu thu hồi theo chính sách gửi lặp
  ghi audit đã lọc, hoàn tất giao dịch rồi trả 204, không có body
```

Với endpoint đọc, ánh xạ entity sang SessionSummary theo danh sách trường được phép. Không xuất token, hash hoặc dữ liệu nội bộ. Dùng bộ xử lý lỗi tập trung để trả application/problem+json. Client dựa vào HTTP và code, hỗ trợ tra cứu bằng traceId. Với trường hợp chưa xác minh được quyền do phụ thuộc lỗi, từ chối thao tác và xử lý theo D21.

**Migration minh họa.** Nếu mô hình vật lý cần chỉ mục truy vấn phiên, thêm migration phiên bản mới trong Auth sau khi đối chiếu D20 và chỉ mục có sẵn. Chạy trên DB trắng và dữ liệu giả bản trước, kiểm số dòng và khả năng đọc lại. Thử lỗi giữa cập nhật và audit để xác nhận giao dịch không lưu dở.

**Test bắt buộc cho ví dụ.** A và B cùng chủ. A thu hồi B thành công, yêu cầu có bảo vệ tiếp theo của B và refresh của B bị từ chối, A vẫn dùng được. C khác chủ không thể thu hồi A. Thử đồng thời refresh và thu hồi để xác nhận không cấp lại quyền đã mất. Kiểm nhật ký không chứa giá trị token mẫu.

### Frontend · Danh sách bài tập

Trang ExerciseList đọc query trên URL. Hook useProblems gọi listProblems qua HTTP client, truyền AbortSignal và bỏ qua phản hồi cũ. Component ProblemList nhận dữ liệu đã ánh xạ. Giữ nguyên problemVersionId khi mở chi tiết.

```text
GET /api/v1/problems?limit=20&difficulty=EASY

// Ví dụ JS sau khi kiểm tra schema tại biên HTTP
function toProblemRow(problem) {
  return {
    id: problem.problemId,
    versionId: problem.problemVersionId,
    name: problem.title,
    difficulty: problem.difficulty,
    tags: problem.tags,
  }
}
```

Giữ tags dạng mảng ID, dùng từ điển đã tải nếu cần hiện nhãn. Tách nhãn “Dễ” khỏi giá trị EASY. Không tự điền tỷ lệ hay trạng thái cá nhân vì ProblemSummary chưa cấp hai trường đó. nextCursor bằng null thì dừng tải thêm. Khách không gửi bộ lọc myStatus khi chưa xác thực.

**Test giao diện.** Mock hai request, cho bộ lọc cũ trả về sau. Chỉ thấy kết quả mới. Kiểm riêng đang tải, lỗi có nút thử lại, 200 với items rỗng, trang cuối, thao tác bàn phím và lỗi có nhãn đọc được. Đổi tài khoản phải xóa dữ liệu cá nhân cũ. Mock không thay thế test tích hợp API.

### Luồng bất đồng bộ · Ví dụ kiểm tra xuyên dịch vụ

Submission ghi kết quả và outbox trong cùng giao dịch. Consumer nhận lại cùng eventId sau mất ACK chỉ tạo một hiệu ứng. Khi revision cũ đến sau, kết quả mới vẫn giữ nguyên. Nếu bản 8 điểm đã duyệt đang được cập nhật lên 9, Learning phải chặn công bố 8 ngay cả khi sự kiện 9 chưa đến. Chỉ gỡ chặn sau đối soát theo D22 §5.2.

## 3. Hợp đồng và tài liệu có thẩm quyền

- [D03 v0.3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6979663) · §3–6 · Gắn Jira, tài liệu, mã yêu cầu, PR và bằng chứng hai chiều. Dùng nhánh từ develop, mở PR về develop, giữ CC viết hoa. Thay đổi quy ước phải được duyệt.
- [D19 v1.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668561) · §3–5 · Mỗi dữ liệu có một chủ ghi. Learning giữ lớp, Lab và bảng điểm. Gọi qua API hoặc sự kiện. Gateway không thay việc kiểm quyền tại service.
- [D20 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · §2–5 · Tham chiếu bằng ID và phiên bản, không FK xuyên DB. Ghim phiên bản đề và test. Giữ lịch sử lần chấm khác với kết quả hiệu lực.
- [D21 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · §2–4 · Web qua /api/v1, nội bộ qua `/internal/v1/<owner>`. Tách schema theo đối tượng. Dùng UTC RFC 3339, ID chuỗi, điểm dạng chuỗi thập phân. Kiểm quyền trước phân trang.
- [D22 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903) · §2–5 · Ghi outbox cùng giao dịch nguồn. Consumer chống lặp theo phạm vi, xét aggregateRevision, không dựa vào thời gian đến. Thử mất ACK, phát lại và bản cũ đến muộn. Không công bố khi còn cập nhật chờ đối soát.
- [D23 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291014) · §3–7 · Judging cô lập việc chạy, áp ngân sách từng test và attempt, thu hồi tài nguyên. Tách lỗi hạ tầng khỏi verdict. Kiểm tra dọn sau khi worker mất. Tham số thử không phải SLA.
- [D24 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323530) · §2–4 · Kiểm lại quyền và trần hỗ trợ trước khi lấy ngữ cảnh. Lọc đầu vào và đầu ra qua adapter. Loại dẫn chứng ngoài tập được cấp, kiểm quota khi lỗi và gửi lặp.
- [D25 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) · §3–4 · Opaque access token, introspection qua HTTPS. Không tái sử dụng kết quả active của request trước. Từ chối yêu cầu tiếp theo sau thu hồi. Kiểm danh tính workload, quyền thao tác và tài nguyên.
- [D26 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904) · §4–5 · Kiểm điều kiện theo từng luồng sau CC-32, CC-42, CC-55. Fixture và mock phải ghi rõ giới hạn. Đủ điều kiện viết mã chưa chứng minh vận hành.
- [D27 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291125) · §1–4 · Đối chiếu DoR, DoD và kết quả kỳ vọng. Lưu phiên bản, môi trường, dữ liệu, hành vi thực tế, kết luận và giới hạn. Chọn ca hai lớp, bốn runtime, AI và phục hồi theo phạm vi.
- [D28 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323823) · §2–6 · Tách tập phát triển và tập khóa, ghi nguồn, quyền dùng và rubric. Không đưa tập khóa vào fixture CI. Ghi mẫu số và bất đồng người chấm. RQ3 phụ thuộc CC-136.
- [D29 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291214) · §2–6 · Tách ca bảo mật, lỗi, sát hạn và tải khỏi smoke test. Ghi môi trường, mức tải, điểm bão hòa và cách phục hồi. TTL và ngưỡng chưa đo vẫn để mở.
- [D30 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7669057) · §3–5 · Tính ảnh hưởng từ base/head, giữ kiểm tra repo và tổng hợp PR. Job bắt buộc bị hủy, bỏ qua sai hoặc thiếu bằng chứng đều không đạt. CC-124 thực hiện.
- [D31 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323935) · §3–5 · Phân biệt kế hoạch, kết quả đã đo và điều kiện mở. Chỉ công bố trong phạm vi bằng chứng. Không suy từ CI xanh sang an toàn sandbox, chất lượng AI hoặc khả năng chịu tải.

## 4. Kiểm chứng và ngoại lệ

Từ gốc repo, dùng JDK 21, Python 3.10+, Node 24 cho lần kiểm chứng này. Ghi phiên bản bản vá và lệnh thực tế trong PR. Với Maven Wrapper trên Linux, dùng sh vì tệp hiện không có bit thực thi.

```sh
npm ci --prefix .github/tooling --ignore-scripts
npm --prefix .github/tooling run check
python3 docs/requirements/check_d17.py
npm ci --prefix frontend --ignore-scripts
python3 scripts/check-quality.py both
npm --prefix frontend test -- --watchAll=false --runInBand
npm --prefix frontend run build
```

Dùng `python3 scripts/check-quality.py both --base origin/develop` trên HEAD sạch đã fetch đủ lịch sử. Chế độ này so sánh merge-base, kiểm nội dung còn tồn tại sau thêm, sửa, đổi tên. Nó không chọn job ứng dụng. [CC-124](https://haixuan.atlassian.net/browse/CC-124) phải tính cả đường dẫn cũ, tệp xóa, hợp đồng, cấu hình dùng chung và consumer theo D30. Không nhầm tập tệp rỗng với test ứng dụng thành công.

Cấu hình Java và mẫu kiểm tra nằm trong `tools/java-quality/`. Đây là công cụ phát triển độc lập, không phải dịch vụ triển khai. Từ gốc repo chạy `python3 scripts/check-quality.py java`. Chế độ `--base` kiểm tra mã Java thay đổi trong cả `backend/` và `tools/java-quality/`.

Mặc định công cụ thử mẫu đạt, sau đó tạo mẫu sai riêng và yêu cầu đúng lý do bị từ chối. Java dùng Spotless 2.44.3 với Palantir 2.50.0, Checkstyle plugin 3.6.0 với engine 10.21.4 trên bản sao tạm. Web dùng ESLint 8.57.1 tương thích react-scripts và Prettier 3.6.2. Theo dõi nâng ESLint cùng quyết định thay toolchain vì nhánh 8 đã hết hỗ trợ. Không thay đổi ứng dụng khi thử mẫu sai.

Tại module JVM thay đổi, chạy `sh ./mvnw verify` hoặc `mvnw.cmd verify` trên Windows với môi trường thử. Q04 áp dụng thí điểm trên Auth ở CC-57. Chỉ triển khai migration khi có schema đã đối chiếu và dữ liệu giả, kiểm DB rỗng, nâng cấp, chạy lại và phục hồi. Không tự chạy migration trên dữ liệu thật.

Ghi rõ AC, SHA, lệnh, môi trường, số test thực chạy, kết quả và giới hạn. FAIL khi có bằng chứng vi phạm. BLOCKED khi thiếu điều kiện kiểm. PASS khi đủ bằng chứng và không còn lỗi chặn. Góp ý ngoài quy ước chỉ là Minor. Ngoại lệ cần phạm vi, lý do, người duyệt, hạn và Jira theo dõi. Không miễn kiểm tra quyền hay rò rỉ dữ liệu bằng ngoại lệ định dạng.

## 5. Nguồn tham khảo

- [Spring Petclinic Microservices · ranh giới dịch vụ](https://github.com/spring-petclinic/spring-petclinic-microservices)
- [Bulletproof React · giới hạn import](https://github.com/alan2207/bulletproof-react/blob/master/docs/project-structure.md)
- [Spring Petclinic · tổ chức Java](https://github.com/spring-projects/spring-petclinic)
- [React · tránh state trùng](https://react.dev/learn/choosing-the-state-structure)
- [Spring Boot · giữ package gốc](https://docs.spring.io/spring-boot/reference/using/structuring-your-code.html)
- [Bulletproof React · cấu trúc feature](https://github.com/alan2207/bulletproof-react)
- [RealWorld React Redux](https://github.com/gothinkster/react-redux-realworld-example-app) chỉ tham khảo cách gom HTTP client. Kho đã lưu trữ từ 2021.

Các mẫu cộng đồng giúp lựa chọn cách tổ chức mã. D19–D31 quyết định ràng buộc nghiệp vụ và nghiệm thu của dự án.
