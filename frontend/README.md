# Frontend CodeChallenging

Ứng dụng React trong [src](src/); cấu hình lệnh và dependency tại [package.json](package.json), phiên bản cài đặt tại [package-lock.json](package-lock.json).

## Cấu trúc

- Trang ExerciseList dùng dữ liệu mẫu cho kiểm thử bộ lọc CC-161. Các trang quản trị, workspace và layout mẫu cũ đã được gỡ.
- Preview CC-58 thuộc [PR #38](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/38).

[Bản thiết kế giao diện tham khảo](../docs/design/frontend.md) giữ nội dung thiết kế riêng. Yêu cầu chính thức và review thiết kế quản lý tại [Confluence CC](https://haixuan.atlassian.net/wiki/spaces/CC/overview).

## Các lệnh trong package.json

Chép [file mẫu môi trường](.env.development.local.example) thành `.env.development.local` để đặt host, cổng và tùy chọn mở trình duyệt của dev server. Preview hiện đọc dữ liệu mẫu trong frontend.

Chạy trong thư mục `frontend`:

```bash
npm ci
npm start
npm run build
npm test -- --watchAll=false
```

Trên PowerShell có thể dùng `npm.cmd`. Đây là các lệnh lấy từ package.json.

Test hành vi dùng React Testing Library và Jest. Mock kiểm tra cách client xử lý phản hồi; cần kiểm thử dịch vụ và trình duyệt để xác nhận tích hợp. Không dùng `--passWithNoTests` để công bố ứng dụng đã PASS.

Đọc [hướng dẫn đóng góp](../CONTRIBUTING.md) trước khi tạo nhánh/PR.

## Preview CC-58

Sau khi chạy `npm start`, mở `/preview/cc-58` để xem Luyện tập và
`/preview/cc-58/classes` để xem Lớp học. Luyện tập lưu các bộ lọc vào URL.
Lớp học dùng lớp, vai trò và bài nộp giả lập. Việc lọc bài nộp theo nhóm trong
preview chỉ minh họa cách hiển thị. Nghiệm thu AC1 và AC4 cần kiểm tra với backend.

Dependencies của preview được khóa bằng `package-lock.json` và không phát sinh phí.

| Dependency | Mục đích và giấy phép | Bảo trì và gỡ bỏ |
| --- | --- | --- |
| [Headless UI](https://github.com/tailwindlabs/headlessui) | Hộp thoại, đóng bằng Escape và quản lý focus. MIT. | Tailwind Labs. Khi thay thế, kiểm tra lại focus và bàn phím trước khi gỡ package. |
| [Lucide React](https://github.com/lucide-icons/lucide) | Biểu tượng điều hướng và trạng thái. ISC. | Dự án Lucide. Có thể thay các icon tại layout và feature rồi gỡ package. |

Giấy phép đối chiếu từ metadata của các package đã khóa.

## Tài khoản và phiên

Mở `/auth` để đăng nhập hoặc quản lý tài khoản. Query `view` hỗ trợ `login`,
`register`, `verify`, `forgot`, `reset`, `password` và `security`.
Màn hình cần phiên sẽ yêu cầu đăng nhập khi phiên không còn hợp lệ.

- Đăng ký gửi email và mật khẩu theo hợp đồng Auth hiện có. Nhập mã thư trong
  cùng trình duyệt để giữ cookie xác minh. Mã không được đưa vào URL.
- Access token chỉ giữ trong bộ nhớ. Cookie refresh do máy chủ quản lý với
  HttpOnly, Secure và SameSite. Tải lại trang khôi phục phiên qua refresh;
  các request đồng thời dùng chung một lượt refresh và chỉ thử lại một lần.
- Trang lớp học dùng cùng phiên với khu vực tài khoản. Đăng xuất, đổi tài khoản,
  đổi mật khẩu và gỡ phương thức sẽ xóa dữ liệu riêng của phiên trước.
- Google/GitHub mở cửa sổ nhà cung cấp. Cho phép popup và xác minh lại tài khoản
  hiện hữu trước khi liên kết hoặc gỡ phương thức. Hủy trên trình duyệt đóng
  cửa sổ; giao dịch chưa hoàn tất phía Auth hết hạn theo chính sách máy chủ.

Để nối backend local, dùng HTTPS và cấu hình `CC_GATEWAY_ORIGIN` theo
`src/setupProxy.js`, cùng origin web trong `AUTH_ORIGIN` của Auth. CRA hỗ trợ
`HTTPS=true`, `SSL_CRT_FILE`, `SSL_KEY_FILE` trong file môi trường cục bộ.
CA của Gateway phải được Node tin cậy; không tắt xác minh TLS.
Không đưa cookie, mã xác minh, token hoặc thông tin nhà cung cấp vào file mẫu.

[Auth API](../backend/auth-service/README.md) mô tả 14 thao tác, cookie và chính sách
xác minh lại. [Bằng chứng kiểm thử](../docs/evidence/CC-59/README.md) phân biệt mock,
trình duyệt với Auth thật và phần OAuth chưa chạy với nhà cung cấp thật.

## Lab của lớp · CC-141

Từ lớp được phép quản lý, chọn “Mở Lab của lớp”, rồi “Soạn Lab mới”. Bốn bước chọn bài, chấm và AI, lịch giao, xem trước dùng API thật; có lưu/mở nháp trên máy chủ. Sinh viên chỉ xem Lab thuộc người nhận và đúng phiên bản đề đã giao. [Phạm vi và kiểm chứng](../docs/evidence/CC-141/README.md). Giao diện nộp mã và bảng điểm chưa thuộc thay đổi này.
