# Learning Service

[CC-139](https://haixuan.atlassian.net/browse/CC-139) triển khai Classroom theo FR-13, NFR-01 và Q1–Q5 đã chốt. Learning sở hữu lớp, mã mời, thành viên, nhóm và phân công trong schema `learning_v1`. Auth sở hữu định danh, phiên và quyền hệ thống `INSTRUCTOR`. Gateway và Learning đều xác minh phiên. Learning quyết định quyền dựa trên người phụ trách, revision thành viên và nhóm hiện hành.

## Chạy cục bộ

- Dùng [nền tảng local](../../infrastructure/docker/platform/README.md), PostgreSQL riêng của Learning và hồ sơ `local`. Thêm `LEARNING_SERVICE_PORT=8086` vào cấu hình platform cũ khi nâng cấp checkout.
- Dùng [mẫu cấu hình](.env.local.example). Learning và Auth dùng cùng `IDENTITY_LEARNING_SECRET`. `LEARNING_RESPONSE_SECRET` dùng riêng cho Learning, khác credential workload và có ít nhất 32 ký tự. Giữ khóa ổn định trong thời hạn replay. Với bộ TLS đã tồn tại từ trước CC-139, cần cấp chứng chỉ và cài credential Learning theo hướng dẫn platform trước khi start.
- Quyền `INSTRUCTOR` được cấp bên Auth, bằng grant có người cấp và lịch sử thu hồi. Khi chạy fixture giả, tạo tài khoản ACTIVE và gán role bằng `auth_v1.account_role` trong DB test, với `granted_by` trỏ tới tài khoản quản trị giả. Sau đó đăng nhập lại với phiên mới. Mã người dùng của trợ giảng là `userId` của tài khoản ACTIVE do Auth cấp.
- UI giảng viên ở `/classes`. Trên môi trường local, đặt `CC_GATEWAY_ORIGIN=https://127.0.0.1:8080` và `NODE_EXTRA_CA_CERTS` trỏ đến `backend/build/tls/ca.pem` trước khi chạy `npm start` từ `frontend`. Frontend gọi API cùng origin, proxy dev chỉ chuyển sang Gateway HTTPS trên loopback.
- Khi chạy Maven verify, cấp PostgreSQL 16 thử nghiệm tách biệt qua `SPRING_DATASOURCE_URL`, `DB_USERNAME`, `DB_PASSWORD`. Test tự cài migration và sử dụng dữ liệu giả. Sau khi build Auth, Gateway và Learning, chạy `python -X utf8 infrastructure/docker/platform/verify_classroom.py` từ thư mục gốc để thử qua HTTPS với container DB mới.

## Hành vi

- Mỗi lớp có thể có nhiều mã đang hiệu lực. Giảng viên đặt `expiresAt`. Danh sách chỉ có mã định danh, hạn và trạng thái. Cùng khóa phát mã trả lại cùng response trong 24 giờ cho người phát còn quyền. Response replay được mã hóa, mã mời chính lưu ở dạng giá trị kiểm tra.
- Một membership cho mỗi lớp và người dùng. Rời lớp giữ lịch sử. Vào lại hợp lệ dùng cùng ID. Giảng viên phải cấp lại khi đã loại thành viên. Cấp trợ giảng lần đầu kiểm tài khoản ACTIVE qua workload scope riêng ở Auth, chỉ trả về trạng thái tồn tại và hoạt động.
- Lớp lưu trữ vẫn đọc được theo quyền hiện hành. Chặn cấp mã, cấp thành viên và phân công mới, giữ thao tác thu hồi. Nhóm gửi lên phải thuộc đúng lớp.
- [OpenAPI Classroom](../contracts/http/v1/classroom.openapi.json) khai hợp đồng HTTP v1. Luồng sinh viên dùng API join. Giao diện sinh viên thuộc CC-137. Quyền cho Lab còn hạn, permit và điểm thuộc luồng CC-141/142.

Nguồn nghiệp vụ nội bộ là [D12 UC13](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093924), [D20 §4.4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675), [D21 §3.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) và [D25](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323679). Các trang được Hải Nguyễn Xuân công bố trên Confluence ngày 23–25/12/2026. [CC-27](https://haixuan.atlassian.net/browse/CC-27) ghi dấu kiểm nguồn OpenAPI 1.0.0.

## Lab · CC-141 và phần tối thiểu CC-142

Learning bổ sung nháp, giao Lab có snapshot, ba chế độ chấm, lịch/hạn, chính sách AI, quyền người nhận và permit. Mở `/classes/:classId/labs` từ trang lớp. [Phạm vi, AC và bằng chứng CC-141](../../docs/evidence/CC-141/README.md); [phần PENDING riêng CC-142](../../docs/evidence/CC-142/README.md). Chưa có tính/công bố/xuất bảng điểm.
