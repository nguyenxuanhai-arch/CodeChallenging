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

Test mẫu “learn react” được bỏ vì không còn khớp giao diện. Bộ test hành vi frontend cần được xây dựng và tích hợp theo [CC-124](https://haixuan.atlassian.net/browse/CC-124); không dùng `--passWithNoTests` để công bố ứng dụng đã PASS.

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
