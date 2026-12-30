# Auth API v1 · CC-57

[CC-57](https://haixuan.atlassian.net/browse/CC-57) · FR-01, NFR-01 · [Đề cương V6 §12](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) · [D20 §4.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D21 §3.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · [D25 §3.3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679).

## Cấp quyền workload cho luồng chấm

[CC-163](https://haixuan.atlassian.net/browse/CC-163) · [OpenAPI nội bộ HTTP v1](../contracts/http/v1/auth-workload.openapi.json) · [D25 §3.3–3.4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) · [D26 G07](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904)

Gọi trực tiếp Auth qua HTTPS nội bộ. POST `/internal/v1/token` dùng Basic với client đã đăng ký và form chỉ gồm `grant_type=client_credentials` cùng một `scope`. Không đưa credential vào URL, log hoặc broker. Auth suy ra đích, không nhận audience hay workerId tự khai. GET `/internal/v1/jwks` trả khóa công khai.

| Client | Scope | Audience | Ràng buộc |
| --- | --- | --- | --- |
| api-gateway, user-service, problem-service | session:inspect | auth-service | Chỉ xác minh phiên |
| problem-service | test-suite:verify | judging-service | Xác minh bộ test |
| problem-service | lease:inspect | submission-service | Kiểm lease của attempt |
| `judging-<workerId>` | test-suite:read | problem-service | sub là judging-service, client_id là client đã xác thực, workerId theo đăng ký |

Đặt `IDENTITY_PROBLEM_SECRET` và, khi chạy Worker, `IDENTITY_JUDGING_WORKERS` riêng cho Auth. Biến thứ hai là danh sách `workerId:secret` cách nhau bằng dấu phẩy, để trống sẽ không đăng ký Worker. Ví dụ định danh worker-01 dùng client judging-worker-01. ID dài 1–96 ký tự ASCII, bắt đầu bằng chữ hoặc số, sau đó có thể có thêm gạch ngang hoặc gạch dưới. Dùng secret ngẫu nhiên riêng từ 32 ký tự, không chứa dấu phẩy. Mỗi Worker chỉ nhận secret của mình. Không commit giá trị thật.

JWT RS256 có issuer auth-service, hạn 60 giây. Bên nhận kiểm chữ ký theo kid, issuer, hạn, subject, đích và scope. Khi đổi cấu hình phải khởi động lại Auth. Khóa ký hiện sinh lại theo tiến trình. Xóa client chặn cấp mới, JWT đã cấp có thể được bên giữ khóa công khai cũ chấp nhận tới khi hết hạn. Không giả định thu hồi tức thời hoặc xoay khóa không gián đoạn.

`WorkloadHttpsTests` chạy Auth với chứng thư tạm do keytool của JDK tạo và client thử. `WorkloadTokensTests` kiểm đổi khóa, hết hạn và thu hồi quyền cấp. Trước khi mở luồng cần đối chiếu D25-E02/E08 trên cấu hình thật. CC-66 AC3 và D25-E03 còn cần Problem, Submission và Judging kiểm Worker, attempt, generation, hạn và phiên bản, từ chối khi không xác minh được và kiểm dấu dữ liệu L4 trên các đầu ra.

## Cấu trúc mã

Package gốc là com.codechallenge.auth. Phiên bản HTTP nằm ở đường dẫn của controller.

- session/api nhận yêu cầu đăng nhập, cấp lại, liệt kê và thu hồi phiên. session/application kiểm tra quyền và điều phối giao dịch. session/domain chứa dữ liệu phiên. session/persistence giới hạn truy vấn theo chủ phiên.
- account quản lý đăng ký, xác minh và mật khẩu. identity quản lý phương thức đăng nhập. oauth xử lý chuyển hướng, trao đổi mã và liên kết.
- mail và profile xử lý yêu cầu gửi thư và tạo hồ sơ. audit lưu sự kiện. security, error và api chứa cấu hình bảo mật, lỗi và phân trang dùng chung.

## Phạm vi

14 thao tác dưới `/api/v1/auth` theo [OpenAPI](../contracts/http/v1/public.openapi.json). Các giá trị thời gian dưới đây là lựa chọn triển khai để thử nghiệm. Chưa dùng làm chính sách phát hành.

- Đăng ký và yêu cầu reset trả 202. Auth ghi yêu cầu gửi thư vào DB. Worker tạo mã ngẫu nhiên, gửi qua SMTP, lưu giá trị băm và thử lại sau một phút nếu gửi lỗi. Reset có hạn 15 phút kể từ khi tạo mã. Mật khẩu dùng PBKDF2-HMAC-SHA256, 600.000 vòng, salt 16 byte.
- Access token opaque có hạn 15 phút. Cookie `cc_refresh` dùng Secure, HttpOnly, SameSite Strict. Refresh yêu cầu Origin khớp chính xác, đổi cả hai token, giữ hạn tối đa 30 ngày của phiên. Auth kiểm lại tài khoản, phiên, hạn và phiên bản quyền trên DB ở mỗi yêu cầu cần quyền. Đổi mật khẩu, gỡ phương thức, đổi trạng thái hoặc vai trò làm mất hiệu lực phiên cũ.
- Để liên kết hoặc gỡ phương thức, đăng nhập lại trong cùng trình duyệt khi còn cookie hợp lệ của chính tài khoản đó. Dùng bearer mới trong 5 phút. Refresh không tính là xác thực lại. Callback kiểm lại phiên gốc, state dùng một lần và cookie `cc_flow`. Trang đích cố định là gốc web. Sau đăng nhập OAuth, web gọi refresh để nhận access token. Nếu trùng email, hướng người dùng đăng nhập bằng phương thức cũ rồi liên kết.
- Flyway quản lý schema auth_v1. Các API JWT cũ đã được gỡ. Bảng cũ trong public được giữ nguyên nếu đã tồn tại. Chưa chuyển dữ liệu cũ sang v1.
- Auth ghi UUID vào outbox cùng giao dịch kích hoạt bằng email hoặc OAuth. Khi chạy ứng dụng, worker gửi lại đến khi User xác nhận. Auth cấp JWT cho workload và xác minh phiên hiện hành ở từng lần introspection. Xem [hợp đồng nội bộ, biến môi trường và cách chạy](../user-service/README.md). [D26 G07](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904) còn mở cho triển khai dùng chung.

## Xác minh đăng ký email

1. Gửi POST `/api/v1/auth/registrations` qua HTTPS. Phản hồi 202 đặt cookie `__Host-cc_registration` với Secure, HttpOnly, SameSite=Strict, Path=/ và Max-Age=900. Phản hồi có cùng dạng khi email đã kích hoạt. Mỗi lần gửi thay cookie trước trong cùng trình duyệt.
2. Trong cùng trình duyệt, nhập mã từ thư của lần đăng ký đó. Gửi POST `/api/v1/auth/email-verifications` với JSON chỉ chứa `proof` và cookie đã nhận. Thiếu cookie, mã khác lượt, dùng lại hoặc quá 15 phút từ lúc đăng ký trả 422. Nếu đổi thiết bị hoặc mất cookie, đăng ký lại trên trình duyệt muốn dùng.
3. Khi xác minh thành công, Auth trả 204 và xóa cookie. Trong cùng giao dịch, Auth khóa tài khoản PENDING, lưu duy nhất hash mật khẩu của lượt đã xác minh, xóa các lượt còn lại, kích hoạt tài khoản và ghi outbox. Các lượt chờ lưu hash mật khẩu, cookie và mã thư dưới dạng băm trong pending_registration. Worker dọn lượt hết hạn.

Cookie là điều kiện bổ sung cho client so với bản OpenAPI D21 trong repo. JSON giữ nguyên. Cần đồng bộ điều kiện cookie với chủ hợp đồng và [CC-59](https://haixuan.atlassian.net/browse/CC-59). Khi thử trên máy, dùng [cấu hình HTTPS](../user-service/README.md). Không đưa mã hoặc cookie vào URL hay log.

Khi nâng cấp, dừng tiến trình Auth cũ trước khi chạy Flyway V6. Các lượt PENDING cũ thiếu ràng buộc trình duyệt phải đăng ký lại. V6 bỏ mật khẩu tạm, mã VERIFY và thư xác minh chờ của cơ chế cũ. Tài khoản đã kích hoạt và luồng RESET được giữ.

## Giới hạn tần suất

Auth đếm theo IP và mẫu đường dẫn trong cửa sổ cố định 60 giây. Áp dụng cho các POST và GET OAuth có 429 trong OpenAPI, trước khi đọc thông tin tài khoản. Khi vượt ngưỡng, Auth trả 429 với mã RATE_LIMITED và Retry-After theo giây. GET danh sách phiên và DELETE thu hồi vẫn hoạt động khi hết lượt đăng nhập.

- `AUTH_REQUESTS_PER_MINUTE` mặc định 30, có thể chỉnh từ 1. Đây là cấu hình thử nghiệm. Mỗi tiến trình có bộ đếm riêng, tối đa 50.000 cặp IP và đường dẫn. Khi đầy, cặp mới nhận 429 tới cửa sổ kế tiếp. Khởi động lại sẽ xóa bộ đếm.
- `AUTH_GATEWAY_IP` là IP kết nối trực tiếp từ Gateway mà Auth tin cậy. Chỉ đặt khi kết nối từ IP đó dành riêng cho Gateway. Ví dụ local dùng loopback trên máy phát triển riêng. Để trống nếu không tin cậy proxy, khi đó các máy sau proxy chia sẻ hạn mức của proxy. Gateway ghi đè X-Auth-Client-IP bằng IP kết nối, bỏ giá trị client gửi.
- Gateway mặc định dùng `lb://AUTH-SERVICE`. Chạy Discovery, Auth và Gateway trước khi gọi /api/v1/auth. Đường dẫn nội bộ và /api/auth/login cũ không được chuyển tiếp.

## Cấu hình và kiểm chứng

[Báo cáo triển khai và log CC-57](../../docs/evidence/CC-57/README.md) ghi kết quả theo AC, ma trận 14 thao tác HTTP và giới hạn tích hợp.

JDK 21, PostgreSQL 17. Chỉ chạy test với DB riêng tên `auth_test`, người dùng DB có quyền tạo schema và bảng. Đặt `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` và `EUREKA_CLIENT_ENABLED=false`. Chạy `mvnw.cmd -B -ntp -DfailIfNoTests=true verify` trong module. Test ghi dữ liệu giả, dùng mail giả và không cần thông tin nhà cung cấp thật.

[Launcher local](../../infrastructure/docker/platform/README.md) mặc định dùng Mailpit để nhận thư thử trên loopback. Khi chạy SMTP ngoài Mailpit, cấu hình host, cổng, thông tin xác thực và STARTTLS qua [.env.local](.env.local.example) khi chạy riêng hoặc [.env của stack](../../infrastructure/docker/platform/.env.example) khi chạy tích hợp. Đặt `AUTH_ORIGIN` là origin HTTPS của web cùng API, không kèm dấu gạch cuối. Với mỗi provider google hoặc github, đặt `AUTH_GOOGLE_CLIENT_ID`, `AUTH_GOOGLE_CLIENT_SECRET` hoặc cặp biến tương ứng cho GitHub và đăng ký chính xác `{origin}/api/v1/auth/oauth/{provider}/callback`. Không ghi URL callback có query, cookie, header Authorization hoặc nội dung thư vào log.

| AC | Bằng chứng kiểm thử | Giới hạn |
| --- | --- | --- |
| 1 | AuthApiTests kiểm đầu vào, email trùng, hash, xác minh, reset, đổi mật khẩu và gửi lại mail | Chưa thử SMTP thật |
| 2 | Hai refresh cùng lúc, phiên A thu hồi B, khác chủ, hết hạn, khóa, đổi quyền, rollback | Đã kiểm giới hạn tần suất trên một tiến trình, chưa đo tải |
| 3 | Kiểm bằng verify_identity.py với Auth, Gateway, User, PostgreSQL và Mailpit thật | Xem phạm vi D25-E02/E08 trong báo cáo |
| 4 | AuthApiTests kiểm callback, PKCE, replay, liên kết và phương thức cuối. ProvidersTests giả lập token endpoint, GitHub API và bộ giải mã Google | Chưa xác minh chữ ký với khóa Google thật hoặc chạy trình duyệt với nhà cung cấp |

## Căn cứ kỹ thuật

Đối chiếu ngày 28/12/2026. Nguồn nội bộ trên Confluence là căn cứ thiết kế. Các nguồn dưới đây là hướng dẫn kỹ thuật của tổ chức phát hành, không xác nhận kết quả tích hợp. Chỉ tham chiếu, không sao chép mã.

- [OWASP Cheat Sheet Series, Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html) nêu số vòng PBKDF2-HMAC-SHA256. Dùng encoder sẵn trong Spring Security để không thêm thư viện băm. Cần đo chi phí thực tế trước phát hành.
- [GitHub Docs, Authorizing OAuth apps](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps) quy định S256 và code verifier. [Google for Developers, OpenID Connect](https://developers.google.com/identity/openid-connect/openid-connect) mô tả nonce và xác minh ID token. Đây là tài liệu trực tiếp của từng nhà cung cấp.
- Flyway Core và module PostgreSQL dùng để quản lý phiên bản SQL theo Q04. Spring Mail dùng để gửi bằng chứng. Spring Security OAuth2 JOSE dùng kiểm chữ ký ID token Google. Dependency do Spring Boot quản lý, tăng kích thước gói và thời gian khởi động. Không đăng ký dịch vụ trả phí.
