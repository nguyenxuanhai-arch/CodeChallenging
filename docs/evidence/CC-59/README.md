# CC-59 · Màn hình tài khoản và phiên

[Jira](https://haixuan.atlassian.net/browse/CC-59) · FR-01, NFR-08 · Kiểm tra ngày 01/01/2027.

## Phiên bản và phạm vi

Nhánh `feature/account-session-client`, nền `9283bbe2b4927b84e6a08e51acd343df629c09a2`
từ `origin/develop`. SHA bàn giao và trạng thái CI được ghi trong PR.
Kết quả trình duyệt áp dụng cho phần mã ứng dụng được lưu trong đợt bàn giao này.
Tên nhánh và mã chức năng theo nghiệp vụ theo chỉ dẫn trực tiếp của người dùng;
mã CC-59 chỉ dùng ở hồ sơ bằng chứng. Môi trường thử đã được dừng, DB tạm đã xóa.

Thêm `/auth` và feature `auth`: đăng ký, xác minh email, đăng nhập, mật khẩu,
phương thức đăng nhập và thu hồi phiên. Trang lớp học dùng cùng phiên.
Không thêm dependency, sửa backend, đổi hợp đồng hoặc workflow CI.
Đăng ký gửi email/mật khẩu theo API hiện có; tên hiển thị không thuộc request này.

## Kết quả theo tiêu chí

| AC | Bằng chứng | Kết quả và giới hạn |
| --- | --- | --- |
| 1 · Form, validation và bí mật | `AccountPage.test.js`, `authClient.test.js`; trình duyệt với Auth thật kiểm mã lỗi, mật khẩu sai, cookie và browser storage | Đạt phần đã kiểm. Access token chỉ ở bộ nhớ; mã nhập qua form, không ở URL. Không đưa log chứa credential vào hồ sơ. |
| 2 · Refresh đồng thời và hết phiên | 2 request danh sách cùng nhận 401 sau khi hết hạn access token trong DB tạm, chỉ phát sinh 1 refresh thật; A thu hồi B, B tải lại bị từ chối, A vẫn hợp lệ | Đạt trong một ứng dụng và hai browser context thử. Unit kiểm thêm refresh bị từ chối, retry tối đa một lần, phản hồi cũ và đăng xuất lúc xác minh lại. Chưa thử tải hoặc nhiều tab trên nhiều browser engine. |
| 3 · Kiểm trình duyệt | Đăng ký/xác minh thật, mã sai, đăng nhập đúng/sai, tài khoản LOCKED, reset qua Mailpit, đổi mật khẩu, đăng xuất | Đạt các ca đã chạy trên Chromium, dữ liệu giả. Không nghiệm thu đồng bộ profile hoặc luồng lớp học với backend trong lượt này. |
| 4 · Google/GitHub, hủy và phương thức cuối | UI chặn gỡ phương thức cuối; Auth thật từ chối link khi chưa xác minh lại; unit kiểm popup hủy, provider từ chối, identity conflict và thành công mô phỏng | Đã triển khai và kiểm mock. Chưa xác nhận đăng nhập/liên kết/gỡ qua Google hoặc GitHub thật; không có cấu hình nhà cung cấp thử trong môi trường này. |

Lượt bàn giao ban đầu đạt **37/37 test frontend**, sáu suite. Kiểm trình duyệt có **20 điểm kiểm tra**
trong [kết quả](browser-results.json), gồm 15 điểm luồng tài khoản, hai điểm phiên,
hai điểm refresh/bàn phím và một ca tài khoản khóa. Đây không phải 20 ca D17 độc lập.

### Sửa lỗi theo review đăng xuất

[Review REQUEST CHANGES](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/113#pullrequestreview-6582692174)
của `xangjjj22-eng` ngày 01/01/2027 chỉ ra khoảng trống của AC2: hai tab dùng chung
cookie refresh nhưng giữ access token riêng. Đăng xuất ở tab A có thể thu hồi A dù
cookie đã chuyển sang B, rồi báo thành công trong khi tải lại vẫn khôi phục B.
Kết quả 37 test và phép thử hai browser context độc lập ban đầu không bao phủ ca này.

Đã kiểm chứng trên mã `2b9156e`: ba ca hồi quy mới thất bại đúng với lỗi khôi phục B.
Bản sửa refresh để xác định phiên theo cookie chung trước khi đăng xuất và tính lại
ID đích ở từng lần gửi/retry. Nếu đổi người dùng, tác vụ cũ dừng. Nếu phiên đổi trong
lúc DELETE đang chạy, client không báo đăng xuất thành công. Không trả thành công
ngầm khi gọi đăng xuất lặp hoặc chưa xác định được phiên.

Sau sửa: **45/45 test frontend**, gồm tám ca hồi quy bổ sung. Ba kịch bản Chromium
dùng tab chung cookie HTTPS/HttpOnly đều đạt: access hết hạn, access còn hạn và
đổi phiên khi retry 401; reload không khôi phục B, phiên độc lập vẫn dùng được.
API của ba kịch bản mới là fixture mô phỏng hợp đồng Auth, không phải Spring Auth.
Không cộng ba ca này vào 20 điểm tích hợp Auth thật đã chạy trước đó.
[Kết quả bổ sung](logout-review-results.json) ghi rõ phạm vi. Chờ Reviewer kiểm tra lại;
không thay kết luận review độc lập bằng kết quả tự kiểm.

## Môi trường và phép thử

- Windows, Node 26.4.0, npm 11.12.1, Python 3.12.10, Java 21.0.9.
  Node local khác phiên bản Node 24.14.0 được tài liệu CI ghim; chưa chạy CI remote.
- Playwright CLI 0.1.27, Chrome/Chromium; viewport 1440 × 1000 và 320 × 760.
  Kiểm sáng/tối, reduced motion, thứ tự Tab, Escape và trả focus của dialog.
  Rà mã bằng `web-design-guidelines`; chưa chứng nhận tuân thủ WCAG toàn ứng dụng.
- Auth được đóng gói lại từ checkout bằng `mvnw.cmd -B -ntp -DskipTests package`.
  Lệnh này bỏ qua test backend; không được tính là backend test PASS.
- PostgreSQL 16 và Mailpit 1.35.1 tạm, database riêng trên tmpfs, email `.invalid`.
  Web thử tại HTTPS loopback 18590, reverse proxy thử tới Auth HTTP loopback 18591;
  DB 18592, SMTP 18593, mailbox 18594. Không đi qua Gateway trong phép thử này.
- Chứng thư tự ký chỉ dùng cho browser context thử với `ignoreHTTPSErrors`.
  Không tắt kiểm TLS của ứng dụng hoặc sửa cấu hình triển khai.
- Mã thư lấy từ Mailpit rồi nhập trong cùng browser context. Access token hết hạn
  được tạo bằng cách đặt `access_until` về quá khứ trong đúng DB giả.
  Ca khóa tài khoản đặt `state='LOCKED'` và tăng `auth_revision` trên tài khoản giả.

## Kiểm tra đã thực hiện

| Kiểm tra | Kết quả |
| --- | --- |
| `npm.cmd ci --prefix frontend --ignore-scripts --no-audit --no-fund` | Thành công theo lockfile; có cảnh báo dependency cũ sẵn có. |
| `npm.cmd --prefix frontend test -- --watchAll=false --runInBand --silent` | 37/37, sáu suite. |
| `npm.cmd --prefix frontend run build` | Thành công; bản cuối dùng `BUILD_PATH=build/app` để giữ log của môi trường thử đang chạy. |
| ESLint và Prettier trên toàn bộ JS/CSS frontend thay đổi | Đạt. |
| `python -X utf8 scripts/check-quality.py web` | Đạt mẫu hợp lệ và từ chối đúng hai mẫu sai. |
| `npm.cmd ci --prefix .github/tooling --ignore-scripts --no-audit --no-fund` | Thành công. |
| `npm.cmd --prefix .github/tooling run check` | Đạt lint tài liệu/YAML, 51 test hợp đồng, OpenAPI và 9 test whitespace. |
| `python -X utf8 docs/requirements/check_d17.py` | 6/6. Chế độ UTF-8 khắc phục encoding mặc định Windows; không sửa script. |
| `git diff --check`, `git diff --cached --check` | Đạt trước bàn giao. |

Kiểm tra `check-quality.py both --base origin/develop` được chạy trên HEAD sạch sau
commit; kết quả và SHA ghi trong PR để tránh tự tham chiếu SHA trong chính commit.
Các test frontend xác minh hành vi client; không thay kết quả phân quyền backend.

## Ảnh kiểm chứng

- [Bảo mật desktop](account-security-desktop.png).
- [Bảo mật màn hình nhỏ](account-security-mobile.png).
- [Đăng nhập màn hình nhỏ](account-login-mobile.png).
- [Giao diện tối](account-security-dark.png).

## Căn cứ và độ tin cậy

- [CC-59](https://haixuan.atlassian.net/browse/CC-59), đọc trực tiếp ngày 01/01/2027:
  mô tả task, bốn AC, không có bình luận tại lần đọc. Jira là nguồn phạm vi công việc.
- [Đề cương V6](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009),
  Hải Nguyễn Xuân duyệt 23/12/2026, trang v7;
  [D13 v1.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093974), trang v2;
  [D16 v1.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290309), trang v5.
  Hồ sơ nội bộ trên Confluence CC có thẩm quyền về yêu cầu; không chứng minh sản phẩm đã đạt.
- [D26 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904), trang v2,
  đọc trực tiếp; chỉ áp điều kiện liên quan luồng tài khoản trong phạm vi này.
- [Hợp đồng public](../../../backend/contracts/http/v1/public.openapi.json) và
  [Auth README](../../../backend/auth-service/README.md) của checkout là căn cứ wire,
  cookie và xác minh lại. Phép thử local xác minh các hành vi nêu ở bảng AC;
  không suy rộng sang nhà cung cấp OAuth, Gateway hay môi trường production.
- Tham khảo bố trí form từ [GitHub](https://github.com/login),
  [LeetCode](https://leetcode.com/accounts/login/) và
  [HackerRank](https://www.hackerrank.com/auth/login), do từng nền tảng công bố trên
  website chính thức, đọc ngày 01/01/2027. Không xác định ngày xuất bản riêng.
  Chỉ đối chiếu nhãn và nhóm thao tác; không sao chép mã hoặc tài sản.
