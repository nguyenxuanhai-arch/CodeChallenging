# Frontend CodeChallenging

Ứng dụng React trong [src](src/); cấu hình lệnh và dependency tại [package.json](package.json), phiên bản cài đặt tại [package-lock.json](package-lock.json).

## Cấu trúc

- `src/pages/`: các trang.
- `src/layouts/`: layout public/admin.
- `src/components/`: thành phần dùng chung.
- `public/`: HTML, manifest và tài nguyên tĩnh đang được tham chiếu.

[Bản thiết kế giao diện tham khảo](../docs/design/frontend.md) giữ nội dung thiết kế riêng. Yêu cầu chính thức và review thiết kế quản lý tại [Confluence CC](https://haixuan.atlassian.net/wiki/spaces/CC/overview).

## Các lệnh trong package.json

Chạy trong thư mục `frontend`:

```bash
npm ci
npm start
npm run build
npm test -- --watchAll=false
```

Trên PowerShell có thể dùng `npm.cmd`. Đây là các lệnh lấy từ package.json; đợt dọn cấu trúc chỉ kiểm chứng CI repository, chưa chạy build hoặc trình duyệt frontend.

Test mẫu “learn react” được bỏ vì không còn khớp giao diện. Bộ test hành vi frontend cần được xây dựng và tích hợp theo [CC-124](https://haixuan.atlassian.net/browse/CC-124); không dùng `--passWithNoTests` để công bố ứng dụng đã PASS.

Đọc [hướng dẫn đóng góp](../CONTRIBUTING.md) trước khi tạo nhánh/PR.
