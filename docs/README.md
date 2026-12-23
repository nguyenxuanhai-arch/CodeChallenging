# Tài liệu trong repository

Repo lưu tài liệu phục vụ mã nguồn và công cụ. Yêu cầu, kế hoạch, quyết định và bằng chứng review quản lý tại [Confluence CC](https://haixuan.atlassian.net/wiki/spaces/CC/overview); trạng thái công việc quản lý tại [Jira CC](https://haixuan.atlassian.net/jira/software/c/projects/CC/boards/34/backlog).

- [Đề cương V6](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) và [CC-14](https://haixuan.atlassian.net/browse/CC-14) quy định hướng sản phẩm. Đối chiếu FR-01–12, các mã dự kiến FR-13–20, AI-01–04 và NFR-01–08 tại [CC-23](https://haixuan.atlassian.net/browse/CC-23).
- [D04 · QĐ-07 và TĐ-05](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7176229), [D07 §7](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897175) và [D08 · D2, D7, T17–22](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897309) quy định ba chế độ chấm Lab trong MVP 1.0. Khi triển khai, đối chiếu FR-07/08/09/14/15 và NFR-02/04 với các tình huống này.
- [CC-16](https://haixuan.atlassian.net/browse/CC-16) · [D10 v0.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668085) cụ thể hóa NFR-01 và NFR-06. Xem §4–11 và §15 về quyền dữ liệu, AI Tutor và Judge. §12–14 quy định 50 lượt/người/ngày, 15 lượt/bài lập trình/ngày, 5 lượt/phút, 30 lượt/giờ và một yêu cầu đang xử lý mỗi người. Lỗi hệ thống không trừ lượt học tập. §17 có 35 ca dự kiến, chưa chạy. Dùng dữ liệu giả, không tự chuyển sang cloud hoặc phát sinh chi phí mới.
- [CC-15](https://haixuan.atlassian.net/browse/CC-15) · [D09 v0.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7995414) quy định AI-01–04, FR-20, NFR-01 và NFR-06. Ba mẫu quyền (tắt, giới hạn, mở rộng) độc lập với ba chế độ chấm Lab. Máy chủ kiểm tra quyền khi nhận và trước khi trả phản hồi. Đối chiếu §13–14 với TC-01–18 khi triển khai. Các ca này chưa có kết quả chạy trong PR tài liệu.
- [Quy tắc cấu trúc thư mục](repository-structure.md).
- [Thiết kế frontend tham khảo](design/frontend.md).
- [Backend](../backend/README.md).
- [Frontend](../frontend/README.md).
- [Hạ tầng cục bộ](../infrastructure/README.md).
- [Quy ước đóng góp](../CONTRIBUTING.md).

Không lưu tracker công việc, bản tuyên bố hoàn thành hoặc hướng dẫn test lặp ở nhiều service. Khi cần giữ thiết kế nguồn riêng, ghi rõ phạm vi, nguồn và trạng thái review; không coi bản tham khảo là baseline.

Đối chiếu cây mã và tài liệu nội bộ ngày 17/12/2026. Cấu trúc này là quy ước repository được trình review trong PR, không chứng nhận chất lượng sản phẩm.
