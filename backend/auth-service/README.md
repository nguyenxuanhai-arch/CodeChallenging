# Auth API v1 · CC-57

[CC-57](https://haixuan.atlassian.net/browse/CC-57) · FR-01, NFR-01 · [Đề cương V6 §12](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) · [D20 §4.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D21 §3.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · [D25 §3.3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679).

## Cấu trúc mã

Package gốc là com.codechallenge.auth. Phiên bản HTTP nằm ở đường dẫn của controller.

- session/api nhận yêu cầu đăng nhập, cấp lại, liệt kê và thu hồi phiên. session/application kiểm tra quyền và điều phối giao dịch. session/domain chứa dữ liệu phiên. session/persistence giới hạn truy vấn theo chủ phiên.
- account quản lý đăng ký, xác minh và mật khẩu. identity quản lý phương thức đăng nhập. oauth xử lý chuyển hướng, trao đổi mã và liên kết.
- mail và profile xử lý yêu cầu gửi thư và tạo hồ sơ. audit lưu sự kiện. security, error và api chứa cấu hình bảo mật, lỗi và phân trang dùng chung.

## Phạm vi

14 thao tác dưới `/api/v1/auth` theo [OpenAPI](../contracts/http/v1/public.openapi.json). Các giá trị thời gian dưới đây là lựa chọn triển khai để thử nghiệm. Chưa dùng làm chính sách phát hành.

- Đăng ký và yêu cầu reset trả 202. Auth ghi yêu cầu gửi thư vào DB. Worker tạo bằng chứng ngẫu nhiên, gửi qua SMTP, lưu giá trị băm và thử lại sau một phút nếu gửi lỗi. Khi chưa cấu hình SMTP, thư ở trạng thái chờ. Bằng chứng có hạn 15 phút. Đăng ký lại sau 15 phút có thể thay mật khẩu của tài khoản chưa xác minh và cấp lại bằng chứng. Mật khẩu dùng PBKDF2-HMAC-SHA256, 600.000 vòng, salt 16 byte.
- Access token opaque có hạn 15 phút. Cookie `cc_refresh` dùng Secure, HttpOnly, SameSite Strict. Refresh yêu cầu Origin khớp chính xác, đổi cả hai token, giữ hạn tối đa 30 ngày của phiên. Auth kiểm lại tài khoản, phiên, hạn và phiên bản quyền trên DB ở mỗi yêu cầu cần quyền. Đổi mật khẩu, gỡ phương thức, đổi trạng thái hoặc vai trò làm mất hiệu lực phiên cũ.
- Để liên kết hoặc gỡ phương thức, đăng nhập lại trong cùng trình duyệt khi còn cookie hợp lệ của chính tài khoản đó. Dùng bearer mới trong 5 phút. Refresh không tính là xác thực lại. Callback kiểm lại phiên gốc, state dùng một lần và cookie `cc_flow`. Trang đích cố định là gốc web. Sau đăng nhập OAuth, web gọi refresh để nhận access token. Nếu trùng email, hướng người dùng đăng nhập bằng phương thức cũ rồi liên kết.
- Flyway quản lý schema auth_v1. Các API JWT cũ đã được gỡ. Bảng cũ trong public được giữ nguyên nếu đã tồn tại. Chưa chuyển dữ liệu cũ sang v1.
- [D26 G07](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904) còn mở trong [catalog](../contracts/catalog.json). Chưa mở đường introspection cho workload. Gateway chuyển các đường dẫn Auth v1 đến Auth qua Eureka, quyền trên phiên do Auth kiểm tra. `ProfileOutbox` ghi UUID cùng giao dịch kích hoạt. Adapter User phải tạo hồ sơ theo UUID một cách idempotent. Hiện chỉ có kiểm thử giao lại bằng adapter giả. Không có worker tự gửi profile sang User.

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
| 2 | Hai refresh cùng lúc, phiên A thu hồi B, khác chủ, hết hạn, khóa, đổi quyền, rollback | Chưa đo tải hoặc kiểm giới hạn tần suất |
| 3 | Retry outbox sau lỗi, kiểm quyền theo chủ phiên và revision | Chưa chạy User, Gateway, D25-E02/E08 liên dịch vụ |
| 4 | AuthApiTests kiểm callback, PKCE, replay, liên kết và phương thức cuối. ProvidersTests giả lập token endpoint, GitHub API và bộ giải mã Google | Chưa xác minh chữ ký với khóa Google thật hoặc chạy trình duyệt với nhà cung cấp |

## Căn cứ kỹ thuật

Đối chiếu ngày 28/12/2026. Nguồn nội bộ trên Confluence là căn cứ thiết kế. Các nguồn dưới đây là hướng dẫn kỹ thuật của tổ chức phát hành, không xác nhận kết quả tích hợp. Chỉ tham chiếu, không sao chép mã.

- [OWASP Cheat Sheet Series, Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html) nêu số vòng PBKDF2-HMAC-SHA256. Dùng encoder sẵn trong Spring Security để không thêm thư viện băm. Cần đo chi phí thực tế trước phát hành.
- [GitHub Docs, Authorizing OAuth apps](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps) quy định S256 và code verifier. [Google for Developers, OpenID Connect](https://developers.google.com/identity/openid-connect/openid-connect) mô tả nonce và xác minh ID token. Đây là tài liệu trực tiếp của từng nhà cung cấp.
- Flyway Core và module PostgreSQL dùng để quản lý phiên bản SQL theo Q04. Spring Mail dùng để gửi bằng chứng. Spring Security OAuth2 JOSE dùng kiểm chữ ký ID token Google. Dependency do Spring Boot quản lý, tăng kích thước gói và thời gian khởi động. Không đăng ký dịch vụ trả phí.
