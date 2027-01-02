# CC-141 · Sửa yêu cầu review PR #114

Đối chiếu trên nền b5c5e49 của PR #114. Thay đổi này xử lý Request changes về token metadata và lỗi format; phần CC-142 vẫn chỉ là hỗ trợ PENDING, chưa bàn giao nghiệm thu.

## Ranh giới phiên và delegation

CatalogIdentity.inspect đọc introspection thành JsonNode, từ chối phản hồi có act, scope hoặc aud trước khi tạo Inspection của phiên thường. Từ chối cả trường có giá trị null. Không đổi LabAccess, Auth token exchange hoặc quyền ADMIN/CONTENT_EDITOR của phiên thường.

CatalogIdentityTests bổ sung một ca phiên thường giữ chủ thể/vai trò và sáu ca delegation (act/scope/aud có giá trị hoặc null) phải trả 401 dù cùng chủ thể có vai trò quản trị.

Verifier HTTPS bổ sung năm ca trên cùng tài khoản giả có ADMIN + CONTENT_EDITOR + INSTRUCTOR: phiên thường đọc quản trị 200, tạo nháp 201; token metadata đọc metadata 200 nhưng đọc/ghi quản trị đều 401. Test dùng Auth phát token thật, Problem thật, HTTPS và PostgreSQL dùng một lần, không dữ liệu thật. Đã chạy đạt 52/52 ca HTTPS, gồm cả năm ca mới; kết quả tại [review-fixes-https.json](review-fixes-https.json).

## Kiểm tra

- Problem Maven verify: 42/42 đạt, không bỏ qua.
- Learning Maven verify: 18/18 đạt, giữ hồi quy decimal và replay.
- Submission Maven verify: 36 đạt, một ca relay CC-68 bỏ qua do không bật fixture ngoài phạm vi.
- Spotless/Checkstyle: 16 tệp Java đạt. Chỉ sửa format ba tệp Labs.java, LabHttpTests.java và SubmissionTests.java từ commit b5c5e49; giữ nguyên hành vi sửa decimal.
- Repository checks, 53 ca hợp đồng/10 OpenAPI, 9 ca whitespace, 6 ca D17 đạt. Frontend lint/format đã kiểm trong cùng phạm vi; thay đổi này không sửa frontend.

Nguồn: [review lỗi decimal](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/114#pullrequestreview-6589829994), [review phân quyền](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/114#pullrequestreview-6589869296), [log CI format](https://github.com/nguyenxuanhai-arch/CodeChallenging/actions/runs/53292993282/job/165042268687). Đây là góp ý và bằng chứng thực thi trong repository của dự án; chưa phải chấp thuận của Reviewer sau sửa. SHA bàn giao và CI mới theo PR #114.
