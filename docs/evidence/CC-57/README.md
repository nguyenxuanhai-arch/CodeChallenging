# CC-57 · Báo cáo triển khai và bằng chứng review

**Trạng thái** · Bản bàn giao kỹ thuật để review. CC-57 chưa đủ bằng chứng nghiệm thu toàn bộ.

**Phiên bản được kiểm** · [Mã nghiệp vụ sau góp ý](https://github.com/nguyenxuanhai-arch/CodeChallenging/commit/aeccd7ae6bf1faaf2cabfe28d617694e3959f109) trên [PR #39](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/39). Chạy local ngày 28/12/2026 (UTC+7) trước khi đóng gói commit. Smoke chạy trước khi thêm ca kiểm tra biên 60 giây. Gateway verify chạy lại sau khi đổi upstream giả sang Reactor Netty. Hash bên dưới gồm bản test đã đổi. [SHA-256](inputs.sha256) tính từ byte Git lưu. Trên Windows, dùng Python từ gốc repo để tránh khác biệt CRLF.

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
| Hồ sơ và kiểm quyền | AC3 thuộc CC-57. [CC-60](https://haixuan.atlassian.net/browse/CC-60) cần đúng một hồ sơ. Đã thử mất xác nhận sau khi writer giả ghi, kiểm pending trong PostgreSQL rồi giao lại đúng UUID. Chưa có writer User thật, restart hai dịch vụ hay introspection. D26 G07 và [catalog](../../../backend/contracts/catalog.json) yêu cầu chủ Auth/D21, [CC-36](https://haixuan.atlassian.net/browse/CC-36) và bên dùng xác nhận hợp đồng, quyền caller và hành vi lỗi trước khi code tích hợp cần quyền. Cần chốt cách chuyển UUID và tên hiển thị theo D20, kiểm D25-E02/E08 trước khi mở luồng. |
| Tần suất | Áp dụng ở Auth cho 10 thao tác có 429 theo D21. Test kiểm trước tra cứu tài khoản, tách IP và thao tác, reset sau 60 giây. [Cấu hình và giới hạn](../../../backend/auth-service/README.md#giới-hạn-tần-suất) áp dụng từng tiến trình. |
| Dọn mã cũ | Phạm vi dọn toàn repo đã được yêu cầu riêng, chưa có Jira riêng. PR đã bỏ API User, Problem và màn quản trị, workspace cũ. Chưa chứng minh chức năng tương đương. Không khôi phục API cũ trong lần sửa này. |

[CC-59](https://haixuan.atlassian.net/browse/CC-59) phụ trách UI tài khoản, [CC-61](https://haixuan.atlassian.net/browse/CC-61) kiểm phiên trên web, [CC-62](https://haixuan.atlassian.net/browse/CC-62) kiểm đổi và khôi phục mật khẩu. [CC-63](https://haixuan.atlassian.net/browse/CC-63) kiểm quyền lớp và tài nguyên, [CC-88](https://haixuan.atlassian.net/browse/CC-88) phụ trách xem/sửa hồ sơ và [CC-115](https://haixuan.atlassian.net/browse/CC-115) phụ trách quản trị. Các tiêu chí đó không thay thế AC3.

## Phần đã triển khai

| Nhóm | Phần triển khai |
| --- | --- |
| Tài khoản | Chuẩn hóa email, ràng buộc duy nhất ở PostgreSQL, PBKDF2-HMAC-SHA256 có salt, xác minh email, đổi và reset mật khẩu. Bằng chứng dùng một lần và có hạn. Worker gửi thư có retry. |
| Phiên và quyền | Access token opaque, cookie refresh, xoay token, phân trang và thu hồi theo chủ phiên. Mỗi yêu cầu Auth cần quyền kiểm lại trạng thái tài khoản, thời hạn và phiên bản quyền. Revoke và audit cùng giao dịch. |
| OAuth | Google và GitHub dùng authorization code. Luồng có state một lần, ràng buộc trình duyệt, PKCE S256 và nonce cho Google. Liên kết cần phiên đã xác thực lại. Chủ danh tính lấy theo provider và subject. |
| Hồ sơ | Khi kích hoạt tài khoản, Auth ghi UUID vào outbox. Giao thất bại có thể chạy lại với cùng UUID. |
| Dữ liệu và cấu hình | Flyway quản lý schema `auth_v1`. Auth v1 dùng [OpenAPI dùng chung](../../../backend/contracts/http/v1/public.openapi.json). Mỗi service có cấu hình local riêng, hạ tầng Docker và Mailpit đặt bên dưới thư mục Docker. |

Nguồn triển khai nằm trong [auth-service](../../../backend/auth-service/README.md). [Migration](../../../backend/auth-service/src/main/resources/db/migration/) và [bộ kiểm thử Auth](../../../backend/auth-service/src/test/java/com/codechallenge/auth/) được lưu cùng mã nguồn.

## Kết quả theo tiêu chí nghiệm thu

| AC | Bằng chứng đã chạy | Kết luận và giới hạn |
| --- | --- | --- |
| AC1 · Mật khẩu, email, reset và lỗi | Kiểm băm, email trùng khác hoa thường, từ chối đăng nhập trước xác minh, bằng chứng hết hạn/dùng lại, gửi lại thư sau lỗi và phản hồi giống nhau khi yêu cầu reset email lạ. HTTP thật trả 202, 204, 401, 422 như kỳ vọng. | Các ca chính đạt local. Đã nhận 429 RATE_LIMITED và Retry-After 49 giây qua Gateway khi thử vượt ngưỡng 2. Phần kiểm tra lỗi chưa bao phủ toàn bộ hợp đồng. |
| AC2 · Vòng đời phiên và quyền | Kiểm CSRF Origin của refresh trong MockMvc, rotation, hai refresh đồng thời chỉ một lần thành công, thu hồi khác chủ, hết hạn riêng access token hoặc cả phiên, khóa tài khoản, thêm/gỡ role và rollback audit. Smoke HTTP kiểm thu hồi phiên B và phiên A tiếp tục dùng được. | Đạt các ca AC2 ở Auth local. Chưa thử refresh qua proxy HTTPS và cookie jar trình duyệt. |
| AC3 · User ID, profile và quyền backend | Outbox giao lại đúng UUID sau lỗi giả lập. Không giao lại mục đã hoàn tất. Các request cần quyền trong Auth đã kiểm danh tính, chủ sở hữu và revision. | **BLOCKED ở mức liên dịch vụ.** User Service hiện chỉ có khung khởi động. Chưa có adapter giao profile thật và chưa có bằng chứng Gateway/dịch vụ đích gọi introspection trên cấu hình đã duyệt. |
| AC4 · Google/GitHub, liên kết và bảo vệ luồng | MockMvc kiểm redirect, callback, state/cookie, PKCE và từ chối gộp theo email trùng. Test mới chạy đủ link request → callback → đăng nhập lại trả cùng UUID → gỡ liên kết và vô hiệu phiên. Hai test provider giả kiểm Google nonce và định danh GitHub. | Đạt môi trường mô phỏng. Chưa chạy với OAuth app thật, HTTPS trình duyệt và khóa ký Google thật. |

## Bao phủ thao tác HTTP

**14/14 thao tác Auth v1 có ca HTTP tự động được ánh xạ.** Phạm vi bao phủ ở đây là thao tác trong OpenAPI. Các lỗi khai báo, trạng thái biên và nhánh nội bộ được đánh giá riêng theo từng dòng.

| Thao tác | Ca kiểm chứng tiêu biểu | Môi trường |
| --- | --- | --- |
| POST `/registrations` | `registration`, `mailRetry`. Email trùng và đầu vào có trường lạ. | MockMvc và HTTP thật |
| POST `/email-verifications` | `registration`. Xác minh 204, dùng lại 422. | MockMvc và HTTP thật |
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

Các đường dẫn trong bảng dùng tiền tố `/api/v1/auth`. [Danh sách 24 ca Auth và Gateway và thời gian từng ca](test-cases.tsv). Chưa đo độ bao phủ dòng hoặc nhánh bằng công cụ instrumentation.

## Môi trường, lệnh và log

| Kiểm chứng | Môi trường và lệnh | Kết quả |
| --- | --- | --- |
| Maven Auth | JDK 21.0.9, Spring Boot 3.5.3, PostgreSQL 17.11 dùng DB `auth_test` tách riêng. Chạy `mvnw.cmd -B -ntp -DfailIfNoTests=true clean verify` từ module, tắt Eureka. | **22/22 PASS**, gồm 18 ca tích hợp, 2 ca provider giả, 1 ca giới hạn và 1 ca khởi động. [Trích log Maven](maven-verify.log.txt). |
| Flyway | DB thử trắng, chạy trong lần Maven trên. Hai Spring context dùng cùng DB thử. | 4 migration V1, V2, V3, V5 cài thành công. Context sau nhận schema v5 và không áp dụng lại. [Log Flyway trong Maven](maven-verify.log.txt). |
| Gateway | JDK 21.0.9, `mvnw.cmd -B -ntp -DfailIfNoTests=true verify`. | **2/2 PASS** gồm HTTP tới upstream giả và khởi động. [Trích log](gateway-verify.log.txt). |
| Tích hợp qua Gateway | JVM Discovery, Gateway, Auth với PostgreSQL 17 và Mailpit v1.35.1 riêng. HTTP loopback, client tự gửi cookie và Origin. | [15 phản hồi đúng kỳ vọng](gateway-smoke.log.txt). Provider giả, chỉ thử callback từ chối qua Gateway. |
| Hồi quy repo | `npm ci --prefix .github/tooling --ignore-scripts`, `npm --prefix .github/tooling run check`, D17, `python -m unittest -v test_platform.py` trong thư mục platform. | Repo đạt, 26 test hợp đồng và 8 test whitespace. D17 đạt 6/6. Platform đạt 6, bỏ qua 1 ca POSIX trên Windows. |
| HTTP và Mailpit trước review | Auth local đang chạy, PostgreSQL và Mailpit thật trên loopback. Một tài khoản giả mới, hai phiên và bằng chứng từ hộp thư thử. | **PASS**, có từng HTTP status dự kiến và thực tế. [Log HTTP đầy đủ đã bỏ thông tin đăng nhập](http-mailpit-smoke.log.txt). |
| Hợp đồng | `npm --prefix .github/tooling run check:contracts`. | **PASS**. [Log hợp đồng](contract-check.log.txt). |
| D17 | `python -X utf8 docs/requirements/check_d17.py`. | **6/6 PASS** cho ma trận truy vết. [Log D17](d17-regression.log.txt). |

Log bàn giao giữ thứ tự bước và kết quả. Tài khoản, mật khẩu, bearer, cookie, mã từ thư và đường dẫn cá nhân cần giữ riêng. Các fixture dùng dữ liệu giả. Phiên cuối của smoke đã thu hồi. Log HTTP trực tiếp, hợp đồng và D17 cũ giữ để đối chiếu. Kết quả local độc lập với CI GitHub.

## Việc cần xác minh khi review

1. Chốt điều kiện G07 và chạy D25-E02/E08 với Auth, Gateway, dịch vụ đích trên cấu hình được duyệt. Kiểm quyền caller nội bộ, thu hồi ở yêu cầu kế tiếp và cách từ chối khi Auth không sẵn sàng.
2. Kết nối adapter User thật để kiểm cùng UUID sau restart/retry, cùng phép tạo hồ sơ idempotent. Outbox riêng tại Auth chưa chứng minh hồ sơ đã xuất hiện ở User.
3. Dùng origin HTTPS và ứng dụng thử Google/GitHub để kiểm callback thật, PKCE, liên kết sau xác thực lại và refresh cookie qua trình duyệt. Dữ liệu giả ở test hiện tại không xác minh khóa ký và chính sách callback của nhà cung cấp.
4. Hiệu chỉnh ngưỡng 30 theo tải thực và đánh giá khi có nhiều instance. Kiểm thêm nâng cấp hoặc phục hồi bằng fixture đại diện trước khi dùng dữ liệu sẵn có. Lượt này chỉ chứng minh migrate trên DB trắng, chạy lại và rollback trong giao dịch test.

## Nguồn đối chiếu

- Nhóm CodeChallenging, đề cương V6 và tiêu chí Jira. Đã kiểm tra bản Confluence v7 và issue tại thời điểm rà soát. Đây là nguồn yêu cầu và điều kiện bàn giao. [Đề cương V6 §12](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) · [CC-57](https://haixuan.atlassian.net/browse/CC-57).
- Nhóm CodeChallenging, thiết kế D20, D21, D25 và D26, công bố trên Confluence. Đã đối chiếu quyền sở hữu dữ liệu, hợp đồng HTTP, introspection và điều kiện G07. Các tài liệu là căn cứ thiết kế, còn kết quả thực thi nằm trong log của lần chạy này. [D20](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) · [D26](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904).
