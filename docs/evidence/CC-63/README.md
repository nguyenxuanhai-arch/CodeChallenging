# CC-63 · Phân quyền backend

[CC-63](https://haixuan.atlassian.net/browse/CC-63) · FR-01, FR-13, NFR-01 · Kiểm tra cục bộ ngày 01/01/2027 (UTC+7). Mã ứng dụng tại [a851ef3](https://github.com/nguyenxuanhai-arch/CodeChallenging/commit/a851ef3), đã tích hợp develop `424c48a` trong lượt trước. Kịch bản và báo cáo đi cùng bản cập nhật này.

## Kết quả và giới hạn

[72/72 phản hồi HTTP khớp kỳ vọng](e2e.json), gồm cả đăng ký, xác nhận và đăng nhập. Đây là một lượt E2E với hai tài khoản giả. [Báo cáo cũ 48 phản hồi](https://github.com/nguyenxuanhai-arch/CodeChallenging/blob/2cc2ac3/docs/evidence/CC-63/e2e.json) dùng bản ghép [CC-66 #92](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/92) tại `37fa63a`. Lượt mới chạy cả Problem và Submission từ cùng checkout.

| AC | Quan sát |
| --- | --- |
| 1 | API quản trị đề trả 401 khi thiếu phiên, hết hạn, bị thu hồi hoặc tài khoản khóa. Phiên thường và ADMIN thiếu CONTENT_EDITOR nhận 403. Đủ cả hai nhận 200. POST chấm lại bằng phiên thường nhận 403 qua Gateway và trực tiếp Submission. DB không có batch mới. |
| 2 | Chủ bài đọc được mã và phiên bản kết quả 1. Tài khoản khác không thấy bài trong lịch sử, cả hai URL chi tiết đều trả 404 qua Gateway và trực tiếp Submission. Không thu hồi được phiên khác chủ. Editor ngoài phạm vi nhận 403 khi đọc và sửa đề, tiêu đề trong DB giữ nguyên và có audit từ chối. |
| 3 | Body nộp bài kèm userId và role nhận 400. Nộp với header giả nhận 201 nhưng DB gắn đúng chủ theo phiên. Query và header giả không đổi chủ hồ sơ, lịch sử hay quyền chấm lại. |
| 4 | PASS trong [36 yêu cầu HTTPS lớp học](classroom-e2e.json), gồm ba ca CC-63 bổ sung. Cùng tài khoản là sinh viên A, trợ giảng nhóm B. Thu hồi phân công qua API khiến URL danh sách B trả 404, lớp A vẫn trả 200 trên cùng phiên. Giả header không cấp quyền danh sách A. |

Phiên bị thu hồi không đọc được bài, phiên khác của cùng chủ vẫn đọc được. Khi dừng Auth, nộp bài qua Gateway và trực tiếp Submission trả 503. Số biên nhận vẫn là một. Thử tạo đề cũng trả 503 và không ghi thêm đề.

## Tái lập

Windows, JDK 21.0.9, Docker Desktop, Python 3. Từ thư mục gốc chạy lệnh sau với đường dẫn báo cáo chưa tồn tại.

```powershell
foreach ($module in 'submission-service','problem-service','user-service','auth-service','api-gateway') {
    Push-Location "backend/$module"
    try {
        .\mvnw.cmd -B -ntp "-DskipTests" package
        if ($LASTEXITCODE) { throw $module }
    } finally { Pop-Location }
}
python -X utf8 infrastructure/docker/platform/verify_identity.py --cc63 . --report "$env:TEMP/cc63-$([guid]::NewGuid()).json"
```

[Kịch bản](../../../infrastructure/docker/platform/verify_authorization.py) dùng năm JVM HTTPS trên loopback, chứng thư tạm, discovery tĩnh, bốn PostgreSQL 17 và Mailpit v1.35.1 dùng một lần. Đăng nhập, nộp bài, tra cứu và introspection qua HTTP thực. SQL thiết lập role, thời hạn, khóa tài khoản và grant theo đề. Dùng fixture Problem CC-68 và cấu hình thực thi giả. Sau khi API tạo biên nhận, SQL đặt phiên bản kết quả 1 để kiểm quyền đọc. Tắt relay, không chạy worker, không chứng minh tính đúng của chấm điểm hoặc luồng chấm lại thành công.

Gateway kiểm phiên cho hồ sơ, bài nộp và quản trị. Chỉ route quản trị yêu cầu ADMIN tại Gateway. Service đích kiểm lại quyền. Auth chỉ nhận một tham số form token tại POST /internal/v1/introspect. Thay đổi role hệ thống tăng auth_revision, phiên cũ mất hiệu lực.

Nguồn chuẩn của nhóm CodeChallenging trên Confluence, đối chiếu ngày 01/01/2027. [D15](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257556) quy định quyền lớp, [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) quy định lỗi, [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) và [D26](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904) quy định xác minh và G07. Kết quả trên chỉ áp dụng cho môi trường thử đã nêu.

## Bổ sung sau PR #112

Develop 9283bbe đã chứa CC-139. Merge tại 72d0f87 giữ route lớp học, dùng bộ kiểm phiên chung CC-63 cho classes và class-memberships. Bản kiểm AC1–AC3 mới vẫn đạt 72/72 phản hồi, ghi trong e2e.json. Gateway có 7 test đạt. Repository checks và D17 đạt. Không thay đổi Learning hay nghiệp vụ lớp.

Jira CC-63 hiện có thêm AC Q25 về token exchange và permit Lab với CC-67. Đây là tiêu chí ngoài bốn AC được kiểm ở bản báo cáo cũ. Phần Auth token exchange đã được bổ sung trong lượt Q25 bên dưới. Learning chưa cung cấp API admissions mà Peers.permit của Submission gọi. Vì vậy chưa đủ nghiệm thu toàn bộ issue hoặc chuyển Done, dù AC4 lớp học đã có thể kiểm thực tế. Cần hoàn thành hợp đồng và provider permit Lab cùng kiểm thử ủy quyền theo D25; không thay thế bằng fixture.

AC4 dùng Auth, Gateway và Learning thật cùng hai PostgreSQL 16 dùng một lần. Tài khoản giả được chuẩn bị bằng SQL, đăng nhập và thay đổi phân công qua API. Đã chạy verify_classroom.py trên Gateway hợp nhất CC-63 và CC-139. Kết quả 36/36 bao gồm cả bước thiết lập. Chưa có review độc lập cho HEAD này.

## Q25 · Ranh giới triển khai

Đối chiếu Jira, D25 §3.3–3.4 và [RFC 8693 của IETF](https://www.rfc-editor.org/rfc/rfc8693.html) (Jones và cộng sự, tháng 01/2020, Standards Track). RFC là nguồn giao thức, hợp đồng dự án quyết định caller và scope. Chỉ tham khảo đặc tả, không sao chép mã.

| Đầu ra | Chủ công việc và tình trạng |
| --- | --- |
| Auth cấp token đại diện người dùng, kiểm phiên nguồn, caller, scope, đích | CC-63, đã triển khai. Submission Basic đúng credential, grant_type token-exchange, subject_token opaque, subject_token_type access_token, audience learning-service, scope submission:admission. |
| JWT và kiểm lại ngữ cảnh phiên | CC-63. sub là UUID người dùng, act.sub là submission-service, sid là phiên nguồn, audience và scope cố định. TTL tối đa 60 giây, không vượt access_until nguồn. Chỉ Learning với session:inspect được introspect token này. Kiểm chữ ký, issuer, hạn và phiên hiện hành. Đổi role, khóa tài khoản hoặc thu hồi phiên nguồn vô hiệu quyền ở lần kiểm tiếp theo. |
| Caller Submission xin ủy quyền khi nhận bài Lab | CC-67 đã có Peers.token dùng token exchange với phiên nguồn. Chưa có E2E permit thật vì chưa có provider Learning. |
| Provider permit, phiên bản Lab và chính sách hạn | CC-141, phối hợp biên nhận và điểm theo CC-142. CC-67 ghi phụ thuộc hai task này trong AC tích hợp. Chưa có admissions ở Learning. CC-139 quản lý lớp, không phải provider permit Lab. |
| JWT workload client_credentials và Worker | CC-163/CC-165. Không mở rộng các luồng này. Riêng submission:admission chuyển sang chỉ token exchange để tránh dùng danh tính workload thay người dùng. |

Không nhận actor, role hoặc userId do caller khai để cấp ủy quyền. Không nhận actor_token, tham số trùng, query hoặc trường ngoài hợp đồng. Không nhận JWT đã ủy quyền làm nguồn để ủy quyền tiếp. Credential sai nhận 401, sai caller/đích/scope nhận 403, sai schema nhận 400. Phiên nguồn sai hoặc mất hiệu lực nhận 401. Introspection token mất hiệu lực trả active=false. Lỗi phụ thuộc không được chuyển thành active=true.

Learning consumer phải kiểm JWKS, issuer, audience, actor, scope và exp, introspect trước quyết định mới, lấy sub đã xác minh và so sánh với người trong yêu cầu permit, rồi kiểm quyền Lab hiện hành ở nguồn. sid chỉ dùng truy vết và xác minh Auth. API này chưa chứng minh người dùng có quyền trên bất kỳ Lab nào. Không thêm route hay dữ liệu Lab dưới CC-63.

Auth đạt 39/39 test với PostgreSQL 17 dùng một lần, JDK 21.0.9, lệnh mvnw.cmd -B -ntp -DfailIfNoTests=true verify. WorkloadHttpsTests.exchangesAndRevalidatesOverHttps cấp token qua TLS thật và introspect trước/sau thu hồi. AuthApiTests.delegationTracksSourceSessionAndRejectsEscalation kiểm caller, đích, scope, giả userId, đổi role, phiên thu hồi và chặn cấp admission bằng client_credentials. WorkloadTokensTests.delegatedClaimsExpiryAndKeyRotation kiểm sid, trần TTL, hết hạn và token từ khóa cũ. Không có lỗi hoặc ca bị bỏ qua. Repository checks và D17 đạt. Hợp đồng được kiểm cả hai grant và từ chối trường ngoài phạm vi. Các lượt E2E 72 và 36 trước đó không được tính là kết quả permit Lab hoặc test token exchange.

## Hồi quy phân biệt token admission và phiên người dùng

Kiểm tra cục bộ ngày 01/01/2027 (UTC+7), tiếp nối HEAD PR #94 `6fadf02`. Nguồn bằng chứng là test trong repository và kết quả Maven cục bộ; đây là tự kiểm, chưa phải review độc lập.

`ClassroomSessionBoundaryTests.admissionCannotCreateClassButUserSessionWithSameInstructorCan` đi qua MockMvc, controller, `ClassroomIdentity.current()`, giải mã JSON, service và PostgreSQL thật. Chỉ phản hồi HTTP của Auth và cấu hình SSL được giả lập trong test, không mock `ClassroomIdentity`. Hai phản hồi introspection cùng `active=true`, cùng người dùng và role `INSTRUCTOR`; phản hồi admission có thêm `act`, `aud`, `scope`, `sid`, `exp`.

- Token admission nhận 401 khi tạo lớp, DB không có lớp mới.
- Phiên người dùng nhận 201, DB có đúng một lớp với `created_by` là subject đã xác minh. Cả hai yêu cầu đều gọi introspection.
- Tạm bỏ dòng từ chối `!actor.userSession()` làm chính test này thất bại: kỳ vọng 401 nhưng thực tế 201. Khôi phục nguyên mã nguồn rồi chạy lại toàn bộ Learning đạt 8/8, không lỗi hoặc skip. Ca admission cũ dùng mock trong `ClassroomHttpTests` đã được thay bằng ca này.

Môi trường: Windows, JDK 21.0.9, Maven Wrapper 3.9.11, PostgreSQL 16.16 trong container dùng một lần, cổng loopback ngẫu nhiên và dữ liệu giả. Tại `backend/learning-service`, cấu hình `SPRING_DATASOURCE_URL`, `DB_USERNAME`, `DB_PASSWORD` tới DB thử riêng rồi chạy `mvnw.cmd -B -ntp -DfailIfNoTests=true verify`. Chạy riêng ca hồi quy bằng `mvnw.cmd -B -ntp -Dtest=ClassroomSessionBoundaryTests test`.

Giới hạn: Auth không chạy thật trong ca này; không chứng minh TLS, cấp hoặc xác minh chữ ký JWT, hay E2E permit Lab. Phụ thuộc Q25 nêu trên vẫn còn.
