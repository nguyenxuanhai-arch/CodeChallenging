# CC-141 · Giao Lab có phiên bản

Bằng chứng triển khai ghi ngày 01/01/2027. Nhánh `feature/CC-141-lab-assignment`, nền `96963aa` của develop. Kết quả cục bộ dưới đây được ghi trước commit bàn giao; SHA, Draft PR và CI của lần bàn giao được liên kết trên CC-141 và CC-142. Không coi các kết quả này là nghiệm thu hoặc phát hành.

## Phạm vi đã chốt

Chủ dự án xác nhận trong phiên làm việc triển khai cả bốn lựa chọn: nháp lưu ở Learning với API riêng; Problem sở hữu nhóm test, giảng viên đặt điểm; triển khai R13 và quyền đọc phiên bản đề đã giao; bổ sung phần PENDING tối thiểu của CC-142 để thử nộp Lab thật. Đây là phạm vi triển khai được chấp thuận, chưa tự sửa baseline Confluence.

- CC-141: soạn bốn bước, lưu/mở nháp, chọn người nhận, phiên bản đề và ngôn ngữ, ba chế độ chấm, điểm nhóm SUBTASK, chính sách AI, lịch và múi giờ; giao một lần, đóng băng cấu hình; đọc Lab và đề đã giao; gia hạn chung; bổ sung/khôi phục người nhận có lý do; admission có thời hạn và lịch sử quyền.
- CC-142: chỉ phần [đăng ký thao tác PENDING](../CC-142/README.md). Không tính, duyệt, công bố, xuất bảng điểm hoặc giải phóng PENDING tự động.
- CC-153 tiêu thụ sự kiện và gửi nhắc hạn; CC-157 thực thi chính sách ở AI; giao diện soạn/nộp mã của luồng Submission: chưa triển khai trong thay đổi này. Không coi chính sách AI được lưu là AI Tutor đã áp dụng quyền.

## Truy vết AC

| Yêu cầu CC-141 | Mã và hợp đồng | Bằng chứng |
| --- | --- | --- |
| Chọn ALL_OR_NOTHING, PARTIAL, SUBTASK theo bài; tổng điểm chính xác, nhóm dương, đủ và không trùng test | `LabInput`, `Labs.scoring`, `LabMetadata`; labs.openapi.json và lab-internal.openapi.json | `LabHttpTests.invalidTotalsAndGroupsRollbackWithoutEvents`, `assignmentPinsAllModesAndReplaysOnePublication`; HTTPS nộp cả ba chế độ |
| Chốt đề, bộ test, cấu hình, ngôn ngữ, hạn, AI trước khi giao | `lab_version`, `lab_item_version`, `lab_deadline_version`, API draft/publications | Kiểm nháp riêng tư, ETag, idempotency, không sửa nháp sau khi giao |
| Thay đề gốc không đổi bản lớp nhận | Lưu ID phiên bản và metadata bộ test tại lúc giao; Problem đọc bản lịch sử qua quyền Learning | HTTPS tạo v69 sau khi giao v68; Lab giữ snapshot và sinh viên đọc đúng nội dung v68 |
| AC-Q1: chỉ gia hạn chung khi đang mở; không rút ngắn hoặc mở lại | `Labs.extend`, If-Match, deadline version và outbox cùng giao dịch | Unit/HTTP và HTTPS: rút ngắn 422, bản cũ 412, gia hạn 201, mở lại 409 |
| Sinh viên mới/vào lại cần xác nhận đích danh, có lý do và giữ hạn chung | `Labs.restore`, lịch sử membership/assignment | `onlyExplicitRestoreGrantsNewMembershipRevision`; đổi nhóm ACTIVE không thu hồi nhầm |
| Thu hồi quyền và admission nhất quán | Cùng khóa dòng lớp với CC-139; JWT delegation + kiểm phiên hiện hành; TTL thử mặc định 15 giây, chặn cấu hình ngoài 1–60 giây | Permit đã cấp được replay đúng request trong TTL; permit hết hạn không gia hạn lại; lần nộp mới sau rời lớp bị chặn |
| UI bốn bước, lưu nháp và xử lý lỗi/đổi phiên | `/classes/:classId/labs`, `features/labs`, dùng AuthProvider hiện hành | React Testing Library và kiểm trình duyệt thật; xem verification.json |

Lab đã giao giữ quyền theo tài nguyên và người nhận được xác nhận. ID test chỉ đi trong hợp đồng nội bộ; trình duyệt không nhận testRefs, input/output ẩn hoặc lý do quản trị của chính sách. Không mở đường `/internal` qua Gateway. Permit chỉ là quyền ngắn hạn; Submission lấy giờ commit biên nhận để quyết định đúng hạn. `allowLate=true` giữ quyền luyện, không tự cho tính điểm.

Outbox lưu `LabAssigned`, `LabDeadlineChanged` và `LabAccessRevoked`. Giao mới hoặc khôi phục/bổ sung người nhận đều ghi `LabAssigned`; thu hồi membership và sự kiện cùng commit. Chưa có relay/consumer thông báo trong phạm vi này. Các bảng snapshot được giữ bất biến qua API, không có quyền sửa sau giao; tài khoản quản trị cơ sở dữ liệu vẫn có khả năng sửa trực tiếp.

## Ranh giới thay đổi

- Learning: `classroom/Lab*.java`, migration V2 và `LabHttpTests` là CC-141, trừ `GradeInput`, `Labs.register`, route grade-operations và bảng `lab_grade_operation` được đánh dấu CC-142 tối thiểu.
- Auth: thêm đúng hai nhánh delegation Learning → Problem `lab:metadata:read`, Problem → Learning `lab:version:read`; giữ Submission → Learning `submission:admission`. Scope workload `grade-operation:register` thuộc CC-142, tách khỏi admission.
- Problem: metadata cho giảng viên được phép giao, cùng bộ cấp quyền đọc đề lịch sử đã giao. Gateway chỉ thêm route công khai cụ thể. Frontend dùng phiên thật, hủy request cũ, không tạo hệ đăng nhập thứ hai.
- Learning thêm `spring-security-oauth2-jose` theo Spring BOM có sẵn để kiểm JWT/JWKS; đây là thư viện Spring Security đang dùng ở các dịch vụ lân cận, giấy phép Apache-2.0, không có dịch vụ hay chi phí mới.

## Kiểm chứng và tái lập

Đã chạy 47 kiểm tra HTTPS (31 CC-141, 16 CC-142), 56 kiểm thử frontend, build/lint/format, 53 kiểm tra hợp đồng và 10 OpenAPI, 9 ca whitespace, 6 ca D17. Năm module backend có tổng 134 ca khai báo: 133 chạy đạt, một ca RabbitMQ relay của CC-68 được bỏ qua vì không bật fixture ngoài phạm vi. Learning có 17 ca, trong đó 9 ca Lab mới. [Kiểm tra giao diện](ui-review.md) ghi phạm vi trình duyệt và giới hạn.

Kết quả chi tiết tại [verification.json](verification.json), [ca HTTPS CC-141](e2e.json) và [phần CC-142](../CC-142/e2e.json). Chỉ lưu trạng thái, tên ca và số đếm, không lưu credential, token, source bài nộp hoặc dữ liệu test ẩn.

Môi trường Windows, JDK 21.0.9, Node 26.4.0, npm 11.12.1, Docker 28.4.0, PostgreSQL 16. Maven wrapper của từng dịch vụ. Chạy `mvnw.cmd -B -ntp verify` tại Auth, Problem, Learning, Submission và Gateway với DB tạm và biến `SPRING_DATASOURCE_URL`, `DB_USERNAME`, `DB_PASSWORD`. Sau khi có jar của cả sáu dịch vụ, kể cả User:

```powershell
python -X utf8 infrastructure/docker/platform/verify_labs.py --report backend/build/lab-check.json
```

Verifier tự tạo PostgreSQL rỗng và chứng chỉ CA cục bộ, bật HTTPS thật giữa Auth/User/Problem/Learning/Submission/Gateway, dùng tài khoản giả, tự dọn JVM/container. Kiểm nâng Learning V1 → V2 giữ lớp cũ và pg_dump/pg_restore giữ snapshot/PENDING. Runtime C là fixture tương thích metadata; không chạy Worker hoặc RabbitMQ. Thành công nhận biên nhận không chứng minh kết quả Judge hay điểm.

Chạy thêm kiểm tra repository theo CONTRIBUTING, D17, lint/format trên tệp frontend thay đổi, toàn bộ frontend test/build, Spotless/Checkstyle trên Java thay đổi, và diff whitespace. Trước commit đã gọi cùng hàm kiểm tra của scripts/check-quality.py với danh sách working tree, bao gồm tệp mới. Khi bàn giao, chạy thêm `python -X utf8 scripts/check-quality.py both --base origin/develop` trên HEAD sạch; kết quả gắn SHA và CI được ghi tại PR/Jira. Review độc lập và nghiệm thu Jira được theo dõi riêng.

## Nguồn và giới hạn xác thực

Yêu cầu lấy từ [CC-141](https://haixuan.atlassian.net/browse/CC-141), đối chiếu [CC-142](https://haixuan.atlassian.net/browse/CC-142), [đề cương V6](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009), [D12](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093924), [D13](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093974), [D15](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257556), [D16](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290309), [D17](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257649), [D20](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675), [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888), [D22](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903), [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679), [D26](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904) và [D04](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7176229).

Đã đọc bản công bố trên Confluence và issue liên quan trong phiên phân tích/triển khai; các trang thiết kế do Hải Nguyễn Xuân duy trì, công bố tháng 12/2026. Đây là nguồn sơ cấp đáng tin cho quyết định dự án vì nằm trong không gian chuẩn và có lịch sử review, không phải bằng chứng phần mềm đã chạy. D21 OpenAPI đính kèm được đối chiếu SHA-256 `7cf36efc44ccbab2fd39eeeb43691d3baa56688c6df1a3ecb3d3cba1055ada93` với catalog. Không gán trạng thái đạt cho toàn bộ D17, D22 hay các gate D26 từ phạm vi kiểm thử này.

Mã nền đối chiếu trực tiếp [GitHub CodeChallenging](https://github.com/nguyenxuanhai-arch/CodeChallenging) trên develop SHA nêu đầu tài liệu và checkout hiện tại. Những mở rộng API nháp/R13 là lựa chọn đã được chủ dự án chấp thuận trong phiên này; cần liên kết quyết định lên hệ thống chung khi được giao cập nhật Jira/Confluence.
