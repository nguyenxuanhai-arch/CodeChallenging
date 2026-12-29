# CC-63 · Phân quyền backend

[CC-63](https://haixuan.atlassian.net/browse/CC-63) · FR-01, FR-13, NFR-01 · Kiểm tra cục bộ ngày 30/12/2026 (UTC+7). Nền develop `caeda3b`, đối chiếu [CC-66, PR #92](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/92) tại `37fa63a`. Hai nhánh chưa hợp nhất.

## Hợp đồng và giới hạn

Gateway kiểm phiên với Auth qua HTTPS cho route hồ sơ và các route quản trị đã đăng ký. Mỗi yêu cầu cần một Bearer duy nhất. Thiếu phiên hợp lệ trả 401, thiếu ADMIN trả 403, lỗi xác minh trả 503. Chỉ chuyển tiếp khi Auth trả active, sub và roles hợp lệ. Không lưu kết quả cấp quyền. Gateway loại bỏ các header tự khai danh tính thông dụng. Service đích phải tự xác minh lại.

Auth nhận đúng một tham số form token tại POST /internal/v1/introspect. Workload cần session:inspect. Thay đổi role hệ thống tăng auth_revision theo CC-57 và vô hiệu phiên cũ. Không thêm role lớp vào Auth, không cấp quyền mặc định.

CC-66 sở hữu route và audit nghiệp vụ Problem. Với quản lý đề, Problem kiểm ADMIN, CONTENT_EDITOR và quyền theo đề. Quản lý test cần thêm CONTENT_TESTS, xuất bản cần CONTENT_PUBLISH. Gateway chỉ kiểm điều kiện chung. Yêu cầu bị chặn trước Problem chỉ có log HTTP tại Gateway. Không mở route quản trị mới hay cấp scope cho Judging.

## Bằng chứng

Windows, JDK 21.0.9, PostgreSQL 17 dùng một lần, dữ liệu giả. Chạy `mvnw.cmd -B -ntp -DfailIfNoTests=true verify` trong từng module. Auth dùng auth_test, Problem dùng problem_test trên loopback và tắt Eureka.

| AC | Ca và kết quả | Giới hạn |
| --- | --- | --- |
| 1 | E2E qua Gateway tới /api/v1/admin/problems. Thiếu Bearer trả 401, phiên thường trả 403, chỉ ADMIN trả 403, thêm CONTENT_EDITOR và đăng nhập lại trả 200. Thu hồi ADMIN khiến phiên cũ nhận 401, phiên mới nhận 403. Auth dừng trả 503. | Route quản trị nằm trên CC-66. Kiểm trực tiếp Problem bổ sung cho luồng qua Gateway. |
| 2 | Hai tài khoản. Danh sách phiên chỉ trả phiên chính chủ. DELETE phiên người khác trả 404 và phiên đích vẫn dùng được. GET hồ sơ qua Gateway và trực tiếp User luôn trả UUID chính chủ dù query và header khai người khác. | Submission chưa có API bài nộp ở SHA nền. |
| 3 | GatewayTelemetryTest kiểm loại bỏ header. AuthApiTests kiểm giả mạo qua query và header, form token lặp trả 400, role chỉ lấy từ DB. | Không suy rộng sang endpoint chưa triển khai. |
| 4 | classAssignmentFixtureChangesWithoutChangingAuthSession dùng cùng phiên Auth thật với quyền giả lập. Lớp A đọc của mình, lớp B chỉ nhóm B1, không công bố điểm. Thu hồi B1 chặn ngay, A còn quyền, cấp lại B1 đọc được. | Chưa đủ bằng chứng nghiệm thu. Fixture chỉ mô phỏng quyết định của Learning. |

Auth đạt 30/30. Problem tại SHA CC-66 đạt 33/33 độc lập. Trong bản sao tạm của CC-66, thay các file Gateway liên quan bằng bản CC-63 và thêm kiểm tra HTTP vào AuthRoutesTests. GET /api/v1/admin/problems không có token trả 401 với mã AUTH_REQUIRED trước bước tìm Problem qua Discovery. Gateway bản ghép đạt 6/6. Không cộng các bộ test thành kết quả tích hợp.

## Kết quả E2E ngày 30/12/2026

[48/48 phản hồi HTTP khớp kỳ vọng](e2e.json) khi chạy [kịch bản CC-63](../../../infrastructure/docker/platform/verify_authorization.py). Số này bao gồm đăng ký, xác nhận và đăng nhập, không phải 48 ca nghiệp vụ độc lập. Các số dưới đây là thứ tự yêu cầu trong mảng JSON, bắt đầu từ 1.

| Yêu cầu | Kiểm tra và kết quả |
| --- | --- |
| 1–17 | Phiên thật của hai tài khoản. Gateway và Problem từ chối truy cập thiếu phiên hoặc giả role. Phiên cũ mất hiệu lực sau mỗi lần cấp role hệ thống. ADMIN thiếu CONTENT_EDITOR bị từ chối. Đủ cả hai đọc được danh sách. |
| 18–22 | Không thể thu hồi phiên khác chủ. Hồ sơ trả đúng UUID. User từ chối dùng token cá nhân để tạo hồ sơ nội bộ. |
| 23–31 | Tạo đề nháp thật, đọc được đề nhưng không có quyền quản lý test. Editor khác có cùng role không thấy đề trong danh sách. GET và PATCH khác quyền qua Gateway và trực tiếp Problem đều trả 403. SQL xác nhận tiêu đề không đổi. |
| 32–35 | Gọi set_problem_editor để cấp rồi thu hồi trên một đề. Cùng phiên và URL nhận 200 rồi 403. Chủ đề vẫn nhận 200 cả hai lần. DB ghi ít nhất bốn sự kiện từ chối của editor thứ hai. Đây là quyền trên đề, chưa chứng minh quyền lớp của AC4. |
| 36–45 | Dùng SQL đặt thời hạn access đã hết hoặc khóa tài khoản, thu hồi phiên qua API, thu hồi ADMIN qua SQL. Các phiên mất hiệu lực đều trả 401. Đăng nhập lại sau khi mất ADMIN trả 403 khi xem danh sách. |
| 46–48 | Dừng Auth. Đọc qua Gateway và trực tiếp Problem đều trả 503. POST qua Gateway trả 503. DB vẫn chỉ có một đề. |

## Tái lập E2E

Build Auth và User từ workspace CC-63. Trong bản sao riêng của CC-66 tại 37fa63a, giữ ProblemRoutes và áp dụng hai file GatewayTelemetry.java, ProfileRoutes.java từ CC-63. Build Gateway và Problem của bản sao. Mỗi module cần một JAR chạy được trong target. Chỉ dùng bản build nội bộ đã kiểm tra.

```powershell
python -X utf8 infrastructure/docker/platform/verify_identity.py --cc63 "$buildRoot" --report "$reportPath"
```

Đặt `$buildRoot` là thư mục gốc bản ghép và `$reportPath` là đường dẫn JSON chưa tồn tại. Script dùng chứng thư tạm, bốn JVM trên loopback, Spring Discovery tĩnh, ba PostgreSQL 17 và Mailpit v1.35.1 dùng một lần. Hai tài khoản đăng ký, xác nhận email và đăng nhập qua Gateway. Quyền hệ thống được đặt qua SQL trong DB giả để kiểm tra hiệu lực phiên, không cần API cấp quyền của CC-115. Không dùng dữ liệu môi trường chung. Báo cáo chỉ được ghi khi hoàn thành toàn bộ kiểm tra.

## Điều kiện kiểm lại

Khi [CC-139](https://haixuan.atlassian.net/browse/CC-139) có phân công thật, service sở hữu bài lấy lớp và chủ bài từ bản ghi gốc. Gọi Learning bằng ủy quyền đúng người, workload, đích, thao tác và thời hạn theo D25. Đối chiếu revision thành viên và nhóm hiện hành. Kiểm lại URL cũ sau thu hồi trên cùng phiên, quyền lớp A và lỗi phụ thuộc 503 không trả dữ liệu. Chưa mở giao tiếp này trước khi có hợp đồng G07. Giữ [CC-122](https://haixuan.atlassian.net/browse/CC-122) cho kiểm chứng xuyên dịch vụ.

Nguồn thiết kế của nhóm CodeChallenging trên Confluence, đối chiếu ngày 30/12/2026. [D15](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257556) quy định phạm vi nhóm, [D20](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) quy định chủ dữ liệu, [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) quy định lỗi, [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679) và [D26](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904) quy định xác minh và G07. Đây là nguồn chuẩn nội bộ cho thiết kế. Kết quả chạy chỉ áp dụng cho cấu hình nêu trên.
