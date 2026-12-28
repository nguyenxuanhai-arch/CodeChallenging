# Đồng bộ danh tính và hồ sơ

[CC-57 AC3](https://haixuan.atlassian.net/browse/CC-57) · [D20 §4.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D25 §3.3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) · [D26 G07](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904)

## Chạy trên máy phát triển

Cấu hình `local,identity` chạy Auth, User và Gateway trên HTTPS loopback với địa chỉ cố định. Chỉ dùng dữ liệu thử. Kiểm tra DB Auth trước khi bật vì worker sẽ xử lý cả các mục outbox đang chờ. Nếu chỉ chạy `local`, các endpoint nội bộ và worker không được bật.

1. Dùng JDK 21 có keytool. Chuẩn bị `.env.local` cho từng module theo [hướng dẫn backend](../README.md). Mỗi DB có schema riêng do role ứng dụng sở hữu. Nếu dùng PostgreSQL tự quản, tạo schema `user_v1` trong User DB cho role User và `auth_v1` trong Auth DB cho role Auth. Setup Docker tạo cả hai schema.
2. Từ gốc chạy `python scripts/identity_env.py` một lần. Script tạo `.env.identity` riêng từng module từ cấu hình local, chứng thư 90 ngày và mật khẩu ngẫu nhiên. Các file riêng nằm ngoài Git. Không gửi file, không đưa vào log hoặc artifact. Khi đổi cấu hình, dừng ba JVM, chuyển ba file cũ ra nơi lưu riêng rồi sinh lại đồng bộ.
3. IntelliJ → Run → Edit Configurations → chọn lần lượt AuthServiceApplication, UserServiceApplication, ApiGatewayApplication. Trong Environment variables chọn file `.env.identity` của chính module. Xóa giá trị Active profiles cũ nếu đang ghi đè biến trong file. Chạy cả ba, không cần Discovery ở chế độ này.
4. Gọi Gateway tại `https://127.0.0.1:8080` nếu dùng cổng mẫu. Chỉ tin cậy chứng thư api-gateway.pem vừa tạo trong thư mục identity tương ứng dưới backend/build cho client thử. Không tắt xác minh TLS. Đăng ký và [xác minh trong cùng trình duyệt](../auth-service/README.md#xác-minh-đăng-ký-email) rồi đăng nhập. GET /api/v1/me/profile với bearer trả hồ sơ cùng userId sau khi đồng bộ.

| Biến trong file được sinh | Nơi dùng |
| --- | --- |
| IDENTITY_TLS_STORE, IDENTITY_TLS_PASSWORD | Mỗi service có đường dẫn PKCS12 và mật khẩu riêng. |
| IDENTITY_PEER_CERT | Auth tin cậy chứng thư User. User và Gateway tin cậy chứng thư Auth. |
| IDENTITY_USER_CERT | Gateway xác minh User khi định tuyến hồ sơ. |
| IDENTITY_AUTH_URL, IDENTITY_USER_URL | URL HTTPS đích. Chỉ cấp cho service cần gọi. |
| IDENTITY_GATEWAY_SECRET, IDENTITY_USER_SECRET | Mỗi client giữ một bí mật của mình. Auth giữ cả hai để xác thực client. |

## Hợp đồng tích hợp thử

Các đường dẫn sau dùng để kiểm chứng AC3. Chưa thay đổi OpenAPI công khai của CC-55 hay phê duyệt G07 cho môi trường dùng chung. Chức năng sửa hồ sơ thuộc [CC-88](https://haixuan.atlassian.net/browse/CC-88).

| Đích | Yêu cầu và kết quả |
| --- | --- |
| Auth POST /internal/v1/token | HTTPS, Basic với client api-gateway hoặc user-service, form grant_type=client_credentials và scope=session:inspect. Sai client trả 401, sai scope trả 403. JWT RS256 có hạn 60 giây, issuer và audience auth-service. |
| Auth POST /internal/v1/introspect | Bearer workload đúng caller và scope, form token chứa access token opaque. Auth trả active=false nếu phiên không hợp lệ. Phiên hợp lệ có sub là UUID và roles hiện hành. Không lưu kết quả để cấp quyền cho lần sau. |
| Auth GET /internal/v1/jwks | Khóa công khai. Một tiến trình Auth thử tự sinh khóa ký khi khởi động. User tra JWKS theo kid. Token đã cấp có thể còn được bên nhận chấp nhận tới khi hết hạn nếu khóa cũ vẫn trong cache. |
| User PUT /internal/v1/profiles/{id} | Chỉ Auth với JWT do Auth ký cho user-service, sub auth-service và scope profile:create. Ghi một lần theo UUID, trả 204 cả khi đã tồn tại. Đăng ký hiện không có tên, dùng “Người học”. Không lấy email làm tên. |
| User GET /api/v1/me/profile | Gateway và User kiểm phiên độc lập. Lấy chủ hồ sơ duy nhất từ sub. Trả userId, displayName, avatarRef và version. Thiếu hoặc mất hiệu lực phiên trả 401. Không xác minh được hoặc chưa có hồ sơ trả 503. Gateway không định tuyến /internal. |

Auth ghi outbox cùng giao dịch kích hoạt. Worker thử tối đa 20 mục mỗi đợt, nghỉ 2 giây và dùng khóa hàng SKIP LOCKED. Chỉ xác nhận sau HTTP 204. Lỗi giao hoặc mất xác nhận giữ bản ghi để thử lại. Một lỗi kéo dài ở mục đầu có thể trì hoãn các mục sau. Chưa tối ưu thông lượng hoặc cấp khóa nhiều instance.

Spring Security OAuth2 JOSE xác minh JWT từ JWKS. Flyway Core và PostgreSQL quản lý schema độc lập của User. Các dependency dùng phiên bản Spring Boot quản lý, tăng dung lượng JAR và thời gian khởi động khi bật migration.

## Kiểm thử độc lập

Sau khi đóng gói ba module bằng JDK 21, chạy `python -X utf8 infrastructure/docker/platform/verify_identity.py` từ gốc. Cần Docker với postgres:17 và axllent/mailpit:v1.35.1. Runner sinh khóa và cổng tạm, chạy JAR thật, dùng hai DB riêng và Mailpit, tự dừng khi kết thúc. Xem [bằng chứng](../../docs/evidence/CC-57/README.md).
