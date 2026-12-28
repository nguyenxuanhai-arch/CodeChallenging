# CC-57 · Báo cáo triển khai và bằng chứng review

**Trạng thái** · AC3 đã qua kiểm thử tích hợp HTTPS trên môi trường thử. Chờ review độc lập. Chưa nghiệm thu toàn bộ CC-57.

**Phiên bản được kiểm** · [Mã và kịch bản tại 76788c2](https://github.com/nguyenxuanhai-arch/CodeChallenging/commit/76788c203fa9f539a8a7d6003c813d6b4ee9755d) trên [PR #39](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/39). Chạy local ngày 28/12/2026 (UTC+7). [SHA-256](inputs.sha256) của 28 đầu vào tính từ byte Git lưu. Kiểm từ gốc repo để tránh khác biệt CRLF.

```python
import hashlib, pathlib, subprocess
for line in pathlib.Path("docs/evidence/CC-57/inputs.sha256").read_text().splitlines():
    expected, path = line.split("  ", 1)
    source = subprocess.check_output(["git", "show", "HEAD:" + path])
    assert hashlib.sha256(source).hexdigest() == expected, path
```

**Phạm vi** · FR-01 và NFR-01 trong [CC-57](https://haixuan.atlassian.net/browse/CC-57). Issue đang In Progress khi đối chiếu. Hai phụ thuộc [CC-55](https://haixuan.atlassian.net/browse/CC-55) và [CC-56](https://haixuan.atlassian.net/browse/CC-56) đều Done. [Danh mục G07](../../../backend/contracts/catalog.json) vẫn ghi điều kiện xác minh liên dịch vụ.

## Đối chiếu sau [review PR #39](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/39#pullrequestreview-6528025016)

| Góp ý | Phạm vi và kết quả |
| --- | --- |
| Gateway | [CC-56](https://haixuan.atlassian.net/browse/CC-56) cung cấp Discovery và routing nền. CC-57 nối Auth v1 qua Gateway. [Smoke HTTP](gateway-smoke.log.txt) kiểm login, refresh, thu hồi, callback từ chối và chặn URL nội bộ. |
| Hồ sơ và kiểm quyền | [CC-60](https://haixuan.atlassian.net/browse/CC-60) cần đúng một hồ sơ. AC3 đã kiểm qua ba JVM và hai DB thật, gồm mất xác nhận, restart, đọc lại sau phục hồi, thu hồi phiên và mất Auth. [Log HTTPS](identity-https.log.txt). |
| Tần suất | Áp dụng ở Auth cho 10 thao tác có 429 theo D21. Test kiểm trước tra cứu tài khoản, tách IP và thao tác, reset sau 60 giây. [Cấu hình và giới hạn](../../../backend/auth-service/README.md#giới-hạn-tần-suất) áp dụng từng tiến trình. |
| Dọn mã cũ | Phạm vi dọn toàn repo đã được yêu cầu riêng, chưa có Jira riêng. PR đã bỏ API User, Problem và màn quản trị, workspace cũ. Chưa chứng minh chức năng tương đương. Không khôi phục API cũ trong lần sửa này. |

[CC-59](https://haixuan.atlassian.net/browse/CC-59) phụ trách UI tài khoản, [CC-61](https://haixuan.atlassian.net/browse/CC-61) kiểm phiên trên web, [CC-62](https://haixuan.atlassian.net/browse/CC-62) kiểm đổi và khôi phục mật khẩu. [CC-63](https://haixuan.atlassian.net/browse/CC-63) kiểm quyền lớp và tài nguyên, [CC-88](https://haixuan.atlassian.net/browse/CC-88) phụ trách xem/sửa hồ sơ và [CC-115](https://haixuan.atlassian.net/browse/CC-115) phụ trách quản trị. Các tiêu chí đó không thay thế AC3.

## AC1 sau [review về xác minh email](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/39#pullrequestreview-6529067375)

Trên 7a337a8, thêm ca kiểm tra hai lượt đăng ký cùng email, mật khẩu khác nhau. Khi chỉ có mã email, API trả 204 thay vì 422. [Log trước và sau sửa](registration-regression.log.txt) ghi nhận lỗi và bốn ca hồi quy. Bản kiểm cuối còn xử lý thư của lượt thứ hai trước khi thử xác minh.

- Auth tách từng lượt chờ, gắn mã thư với cookie bảo mật của trình duyệt. Chỉ lưu mật khẩu chính thức khi cả hai khớp. Hai lượt đều nhận 202. Không tự gộp OAuth.
- Hai xác minh đồng thời cho đúng một kết quả 204 và một 422. Mật khẩu của lượt thắng đăng nhập được, lượt còn lại bị từ chối. Có ca riêng cho hết hạn và phát lại.
- [HTTPS qua Gateway và Mailpit](identity-https.log.txt) kiểm thiếu cookie và ghép chéo đều trả 422. Xác minh lượt thứ hai trả 204, đăng nhập bằng mật khẩu trước trả 401 và mật khẩu sau trả 201. Client thử truyền cookie chủ động, chưa kiểm bằng trình duyệt.
- [Hướng dẫn nâng cấp và thay đổi client](../../../backend/auth-service/README.md#xác-minh-đăng-ký-email). V6 vô hiệu mã xác minh cũ, người đang chờ phải đăng ký lại. Tách biệt với RESET. Đã áp SQL V1–V5 cho dữ liệu giả gồm ACTIVE và PENDING, sao lưu, chạy SQL V6 và kiểm bản ghi, sau đó phục hồi V5 sang DB khác. Kiểm Flyway tự động trên DB trắng và khi khởi động lại.

## Phần đã triển khai

| Nhóm | Phần triển khai |
| --- | --- |
| Tài khoản | Chuẩn hóa email, ràng buộc duy nhất ở PostgreSQL, PBKDF2-HMAC-SHA256 có salt, xác minh email, đổi và reset mật khẩu. Bằng chứng dùng một lần và có hạn. Worker gửi thư có retry. |
| Phiên và quyền | Access token opaque, cookie refresh, xoay token, phân trang và thu hồi theo chủ phiên. Mỗi yêu cầu Auth cần quyền kiểm lại trạng thái tài khoản, thời hạn và phiên bản quyền. Revoke và audit cùng giao dịch. |
| OAuth | Google và GitHub dùng authorization code. Luồng có state một lần, ràng buộc trình duyệt, PKCE S256 và nonce cho Google. Liên kết cần phiên đã xác thực lại. Chủ danh tính lấy theo provider và subject. |
| Hồ sơ | Auth ghi outbox cùng giao dịch kích hoạt. Worker dùng JWT ngắn hạn gửi PUT qua HTTPS. User tạo theo UUID duy nhất, bỏ qua bản trùng. Gateway và User kiểm từng phiên qua introspection và chỉ cho đọc hồ sơ chính chủ. |
| Dữ liệu và cấu hình | Flyway quản lý schema `auth_v1`. Auth v1 dùng [OpenAPI dùng chung](../../../backend/contracts/http/v1/public.openapi.json). Mỗi service có cấu hình local riêng, hạ tầng Docker và Mailpit đặt bên dưới thư mục Docker. |

Nguồn triển khai nằm trong [auth-service](../../../backend/auth-service/README.md). [Migration](../../../backend/auth-service/src/main/resources/db/migration/) và [bộ kiểm thử Auth](../../../backend/auth-service/src/test/java/com/codechallenge/auth/) được lưu cùng mã nguồn.

## Kết quả theo tiêu chí nghiệm thu

| AC | Bằng chứng đã chạy | Kết luận và giới hạn |
| --- | --- | --- |
| AC1 · Mật khẩu, email, reset và lỗi | Kiểm băm, email trùng khác hoa thường, từ chối đăng nhập trước xác minh, bằng chứng hết hạn/dùng lại, gửi lại thư sau lỗi và phản hồi giống nhau khi yêu cầu reset email lạ. HTTP thật trả 202, 204, 401, 422 như kỳ vọng. | Các ca chính đạt local. Đã nhận 429 RATE_LIMITED và Retry-After 49 giây qua Gateway khi thử vượt ngưỡng 2. Phần kiểm tra lỗi chưa bao phủ toàn bộ hợp đồng. |
| AC2 · Vòng đời phiên và quyền | Kiểm CSRF Origin của refresh trong MockMvc, rotation, hai refresh đồng thời chỉ một lần thành công, thu hồi khác chủ, hết hạn riêng access token hoặc cả phiên, khóa tài khoản, thêm/gỡ role và rollback audit. Smoke HTTP kiểm thu hồi phiên B và phiên A tiếp tục dùng được. | Đạt các ca AC2 ở Auth local. Chưa thử refresh qua proxy HTTPS và cookie jar trình duyệt. |
| AC3 · User ID, profile và quyền backend | [Kịch bản chạy lại](../../../infrastructure/docker/platform/verify_identity.py) và [log kết quả](identity-https.log.txt). | **Đạt trong cấu hình tích hợp local,identity**. G07 vẫn cần xác nhận trước khi mở cho môi trường dùng chung. |
| AC4 · Google/GitHub, liên kết và bảo vệ luồng | MockMvc kiểm redirect, callback, state/cookie, PKCE và từ chối gộp theo email trùng. Test mới chạy đủ link request → callback → đăng nhập lại trả cùng UUID → gỡ liên kết và vô hiệu phiên. Hai test provider giả kiểm Google nonce và định danh GitHub. | Đạt môi trường mô phỏng. Chưa chạy với OAuth app thật, HTTPS trình duyệt và khóa ký Google thật. |

## Kiểm chứng AC3 sau [review ngày 28/12/2026](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/39#pullrequestreview-6528269045)

Từ gốc chạy `python -X utf8 infrastructure/docker/platform/verify_identity.py` sau khi clean verify ba module. Windows, JDK 21.0.9, PostgreSQL 17 riêng từng dịch vụ và Mailpit v1.35.1. Gateway, Auth và User chạy HTTPS bằng chứng thư tạm, địa chỉ cố định, không qua Eureka. Tài khoản giả tạo qua đăng ký và email. Kiểm tra trực tiếp DB chỉ trên container dùng một lần. [Cấu hình, endpoint và cách chạy IDE](../../../backend/user-service/README.md).

| Tình huống | Kỳ vọng và thực tế |
| --- | --- |
| Khởi tạo và khôi phục | Flyway tạo schema User, giữ dữ liệu mẫu trong public. Sau pg_dump và pg_restore sang DB khác, User khởi động lại, API qua Gateway trả 200 với đúng hồ sơ đã sửa. |
| Mất xác nhận | Trigger trong DB Auth làm lỗi cập nhật delivered_at sau khi User đã ghi. Xác nhận pending, dừng Auth, đổi tên và version tại User, bỏ trigger và chạy lại Auth. Đúng một hàng ở User trùng UUID đăng nhập, version 2 và tên mới được giữ. Outbox chuyển sang đã giao. |
| Danh tính dịch vụ | Không công khai introspection qua Gateway (404). Thiếu workload hoặc sai bí mật trả 401. Sai scope hoặc audience trả 403. Token kiểm phiên cũ bị Auth từ chối sau restart và thay khóa. |
| Chủ sở hữu và hiệu lực phiên | Header tự khai không cấp quyền. Thu hồi B làm lần đọc kế tiếp trả 401 tại Gateway và User, A vẫn 200. Thay đổi vai trò làm A bị từ chối, đăng nhập lại thành công. Khi Auth dừng, Gateway và User trả 503 cho phiên vừa được chấp nhận. |

Tổng cộng 33/33 đối chiếu HTTP đạt. Runner kiểm riêng UUID, số bản ghi, trạng thái outbox, nội dung phục hồi và một số dấu nhận biết bí mật trong log. Đây là bằng chứng chức năng cho D25-E02 và một phần E08. Chưa đo tải D14, kiểm toàn bộ audit, backup, luân chuyển bí mật vận hành hoặc triển khai nhiều instance. Tên mặc định là “Người học” do Auth chưa nhận tên khi đăng ký. Không mở API sửa hồ sơ.

## Bao phủ thao tác HTTP

**14/14 thao tác Auth v1 có ca HTTP tự động được ánh xạ.** Phạm vi bao phủ ở đây là thao tác trong OpenAPI. Các lỗi khai báo, trạng thái biên và nhánh nội bộ được đánh giá riêng theo từng dòng.

| Thao tác | Ca kiểm chứng tiêu biểu | Môi trường |
| --- | --- | --- |
| POST `/registrations` | `registration`, `mailRetry`, `onlyVerifiedRegistrationCanSetPassword`. Email trùng vẫn trả 202 và cấp cookie riêng. | MockMvc và HTTPS |
| POST `/email-verifications` | Mã và cookie cùng lượt trả 204. Thiếu cookie, ghép chéo, hết hạn hoặc phát lại trả 422. | MockMvc và HTTPS |
| POST `/password-resets` | `resetOnce`, `resetForUnknownAddressHasSamePublicResponse`. Hai phản hồi công khai đều 202, chỉ email hợp lệ nhận thư. | MockMvc và HTTP thật |
| POST `/password-reset-confirmations` | `resetOnce`, `expiredProof`. Dùng lại hoặc hết hạn trả 422, mật khẩu và phiên cũ bị từ chối. | MockMvc và HTTP thật |
| POST `/password-changes` | `passwordChangeAndPaging`. Đổi mật khẩu trả 204 và refresh cũ bị từ chối. | MockMvc |
| POST `/sessions` | `rotation`, `registration`. Login 201, cookie Secure/HttpOnly, tài khoản chưa xác minh trả 401. | MockMvc và HTTP thật |
| GET `/sessions` | `revokeOnlyOwned`, `oldRoutesAreClosedAndHealthIsPublic`. Phiên đang hoạt động trả danh sách, thiếu bearer hoặc dùng bearer bị thu hồi trả 401. | MockMvc và HTTP thật |
| POST `/sessions/refresh` | `rotation`. Origin sai trả 401, Origin đúng trả 200, refresh cũ dùng lại trả 401. `concurrentRefresh` kiểm cùng token ở tầng nghiệp vụ. | MockMvc và service |
| DELETE `/sessions/{sessionId}` | `revokeOnlyOwned`. Khác chủ 404, đúng chủ 204. | MockMvc và HTTP thật |
| GET `/methods` | `githubLinkSignInAndUnlinkThroughHttp`, `accessExpiryAndRoleRemovalInvalidateAuthorization`. Kiểm danh sách, limit sai và bearer hết hạn. | MockMvc và HTTP thật cho phương thức email |
| DELETE `/methods/{methodId}` | `githubLinkSignInAndUnlinkThroughHttp`, `linkNeedsFreshLiveSession`. Gỡ thành công 204, phương thức cuối 409, phiên trước khi gỡ bị vô hiệu. | MockMvc |
| GET `/oauth/{provider}/authorize` | `oauthBrowserAndReplay`, `githubLinkSignInAndUnlinkThroughHttp`. Redirect tới provider dự kiến, không dùng redirect từ request, challenge S256. | MockMvc |
| POST `/oauth/{provider}/link-requests` | `githubLinkSignInAndUnlinkThroughHttp`, `linkNeedsFreshLiveSession`. Phiên chưa xác thực lại 403, phiên hợp lệ có URL và cookie. | MockMvc |
| GET `/oauth/{provider}/callback` | `oauthBrowserAndReplay`, `githubLinkSignInAndUnlinkThroughHttp`. Cookie sai hoặc replay trả 400, callback hợp lệ trả 303, login GitHub sau liên kết giữ UUID. | MockMvc, provider giả |

Các đường dẫn trong bảng dùng tiền tố `/api/v1/auth`. [Danh sách 27 ca Auth mới và 3 ca Gateway, User trước đó](test-cases.tsv). Chưa đo độ bao phủ dòng hoặc nhánh bằng công cụ instrumentation.

## Môi trường, lệnh và log

| Kiểm chứng | Môi trường và lệnh | Kết quả |
| --- | --- | --- |
| Maven Auth | JDK 21.0.9, Spring Boot 3.5.3, PostgreSQL 17.11 dùng DB `auth_test` tách riêng. Chạy `mvnw.cmd -B -ntp -DfailIfNoTests=true clean verify` từ module, tắt Eureka. | **27/27 PASS**, gồm 22 ca tích hợp, 2 ca provider giả, 1 ca giới hạn, 1 ca workload và 1 ca khởi động. [Trích log Maven](maven-verify.log.txt). |
| Flyway | DB thử trắng, chạy trong lần Maven trên. Hai Spring context dùng cùng DB thử. | 5 migration V1, V2, V3, V5, V6 cài thành công. Context sau nhận schema v6 và không áp dụng lại. [Log Flyway trong Maven](maven-verify.log.txt). |
| Gateway trước sửa AC1 | JDK 21.0.9, `mvnw.cmd -B -ntp -DfailIfNoTests=true clean verify`. | **2/2 PASS** gồm HTTP tới upstream giả và khởi động. [Trích log](gateway-verify.log.txt). |
| User trước sửa AC1 | Cùng lệnh clean verify, tắt Eureka. | [1/1 khởi động](user-verify.log.txt). Các luồng nghiệp vụ được xác minh bằng runner HTTPS. |
| AC1 và AC3 qua HTTPS | [Kịch bản](../../../infrastructure/docker/platform/verify_identity.py) chạy bằng JAR thật. | [33/33 phản hồi](identity-https.log.txt) và các kiểm tra DB đạt. |
| Tích hợp qua Gateway trước AC3 | JVM Discovery, Gateway, Auth với PostgreSQL 17 và Mailpit v1.35.1 riêng. HTTP loopback, client tự gửi cookie và Origin. | [15 phản hồi đúng kỳ vọng](gateway-smoke.log.txt). Provider giả, chỉ thử callback từ chối qua Gateway. |
| Hồi quy repo | `npm ci --prefix .github/tooling --ignore-scripts`, `npm --prefix .github/tooling run check`, D17, `python -m unittest -v test_platform.py` trong thư mục platform. | Repo đạt, 26 test hợp đồng và 8 test whitespace. D17 đạt 6/6. Platform đạt 6, bỏ qua 1 ca POSIX trên Windows. |
| HTTP và Mailpit trước review | Auth local đang chạy, PostgreSQL và Mailpit thật trên loopback. Một tài khoản giả mới, hai phiên và bằng chứng từ hộp thư thử. | **PASS**, có từng HTTP status dự kiến và thực tế. [Log HTTP đầy đủ đã bỏ thông tin đăng nhập](http-mailpit-smoke.log.txt). |
| Hợp đồng | `npm --prefix .github/tooling run check:contracts`. | **PASS**. [Log hợp đồng](contract-check.log.txt). |
| D17 | `python -X utf8 docs/requirements/check_d17.py`. | **6/6 PASS** cho ma trận truy vết. [Log D17](d17-regression.log.txt). |

Log bàn giao giữ thứ tự bước và kết quả. Tài khoản, mật khẩu, bearer, cookie, mã từ thư và đường dẫn cá nhân cần giữ riêng. Các fixture dùng dữ liệu giả. Phiên cuối của smoke đã thu hồi. Log HTTP trực tiếp, hợp đồng và D17 cũ giữ để đối chiếu. Kết quả local độc lập với CI GitHub.

## Việc cần xác minh khi review

1. Trình kết quả liên dịch vụ để chủ Auth/D21, CC-36 và bên dùng xác nhận G07. Chưa thay đổi baseline dùng chung.
2. Đồng bộ yêu cầu cookie HTTPS với chủ OpenAPI và CC-59. Reviewer đã rút yêu cầu xác nhận hành chính cho việc dọn mã cũ.
3. Dùng origin HTTPS và ứng dụng thử Google/GitHub để kiểm callback thật, PKCE, liên kết sau xác thực lại và refresh cookie qua trình duyệt. Dữ liệu giả ở test hiện tại không xác minh khóa ký và chính sách callback của nhà cung cấp.
4. Hiệu chỉnh ngưỡng 30 theo tải thực và đánh giá nhiều instance. Đã kiểm phục hồi riêng schema User và fixture Auth V5, chưa kiểm phục hồi toàn hệ thống.

## Nguồn đối chiếu

- Nhóm CodeChallenging, đề cương V6 và tiêu chí Jira. Đã kiểm tra bản Confluence v7 và issue tại thời điểm rà soát. Đây là nguồn yêu cầu và điều kiện bàn giao. [Đề cương V6 §12](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) · [CC-57](https://haixuan.atlassian.net/browse/CC-57).
- Nhóm CodeChallenging, thiết kế D20, D21, D25 và D26, công bố trên Confluence. Đã đối chiếu quyền sở hữu dữ liệu, hợp đồng HTTP, introspection và điều kiện G07. Các tài liệu là căn cứ thiết kế, còn kết quả thực thi nằm trong log của lần chạy này. [D20](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) · [D26](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904).
