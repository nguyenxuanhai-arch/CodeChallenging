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

Jira CC-63 hiện có thêm AC Q25 về token exchange và permit Lab với CC-67. Đây là tiêu chí ngoài bốn AC được kiểm ở bản báo cáo cũ. Auth hiện chỉ nhận client_credentials tại SessionIntrospection.token. Learning chưa cung cấp API admissions mà Peers.permit của Submission gọi. Vì vậy chưa đủ nghiệm thu toàn bộ issue hoặc chuyển Done, dù AC4 lớp học đã có thể kiểm thực tế. Cần hoàn thành hợp đồng và provider permit Lab cùng kiểm thử ủy quyền theo D25; không thay thế bằng fixture.

AC4 dùng Auth, Gateway và Learning thật cùng hai PostgreSQL 16 dùng một lần. Tài khoản giả được chuẩn bị bằng SQL, đăng nhập và thay đổi phân công qua API. Đã chạy verify_classroom.py trên Gateway hợp nhất CC-63 và CC-139. Kết quả 36/36 bao gồm cả bước thiết lập. Chưa có review độc lập cho HEAD này.
