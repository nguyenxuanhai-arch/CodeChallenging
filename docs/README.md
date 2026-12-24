# Tài liệu trong repository

Repo lưu tài liệu phục vụ mã nguồn và công cụ. Yêu cầu, kế hoạch, quyết định và bằng chứng review quản lý tại [Confluence CC](https://haixuan.atlassian.net/wiki/spaces/CC/overview); trạng thái công việc quản lý tại [Jira CC](https://haixuan.atlassian.net/jira/software/c/projects/CC/boards/34/backlog).

- [Đề cương V6](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) và [CC-14](https://haixuan.atlassian.net/browse/CC-14) quy định hướng sản phẩm. Đối chiếu FR-01–20, AI-01–04 và NFR-01–08 tại [CC-23](https://haixuan.atlassian.net/browse/CC-23).
- [D04 · QĐ-07 và TĐ-05](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7176229), [D07 §7](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897175) và [D08 · D2, D7, T17–22](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897309) quy định ba chế độ chấm Lab trong MVP 1.0. Khi triển khai, đối chiếu FR-07/08/09/14/15 và NFR-02/04 với các tình huống này.
- [CC-20](https://haixuan.atlassian.net/browse/CC-20) · [D14 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323074) quy định NFR-01–08 và bằng chứng E01–E08. Đo riêng 30 phiên/5 bài và 100 phiên/30 bài trên dữ liệu giả, chi mới 0 đồng. Tách chờ, biên dịch, chạy, nội dung AI đầu tiên và phản hồi hoàn chỉnh (§4–5). Báo riêng độ sẵn sàng trong giờ Lab và toàn tháng. Phân biệt lỗi worker với mất máy chính (§6). Chưa có kết quả benchmark hoặc SLA.
- [CC-19](https://haixuan.atlassian.net/browse/CC-19) · [D13 v1.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093974) quy định 24 chức năng và 48 ca kiểm tra dự kiến. D13 §1 cho phép nộp nhiều lần có kiểm soát tần suất, yêu cầu giảng viên xác nhận khi vào lại Lab còn hạn, cho xem trước mục được phép và ghi dấu sửa thảo luận. Không dùng số FR trước V5 để gắn việc. D13 §4 ánh xạ mã cũ sang V6, ví dụ FR-28/29 cũ thành FR-13, FR-49 cũ thành FR-20. D12 Q3-A áp dụng cho nháp, D12 Q1-A và Q2-A cho vào muộn và trùng vai, D12 Q4-A cho nhắc hạn. D13 Q2-A áp dụng khi quay lại lớp. Theo §4, FR-19 cũ thuộc FR-08, FR-20 và FR-21 cũ thuộc FR-03, FR-39 cũ và phần lịch hoạt động của FR-40 cũ thuộc FR-02. Heatmap chưa bắt buộc. FR-38 cũ ngoài MVP.
- [CC-18](https://haixuan.atlassian.net/browse/CC-18) · [D12 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8093924) mô tả 5 vai trò, 25 use case và 4 hành trình. Khi triển khai FR-05, FR-13–15, FR-17 và FR-19, đối chiếu §1 và §7 với các trường hợp sau.
  - Q1-A và Q2-A. Giảng viên bổ sung đích danh sinh viên mới vào Lab còn hạn, giữ hạn chung và lưu lý do. Không kiêm trợ giảng và sinh viên cùng lớp. Phân quyền độc lập giữa các lớp.
  - Q3-A. Khi nháp trên máy chủ mới hơn, giữ mã đang soạn và cho chọn tải bản mới hoặc xác nhận ghi đè.
  - Q4-A. Nhắc một lần trước hạn 24 giờ nếu còn bài chưa nộp đúng hạn. Giao trong 24 giờ cuối chỉ gửi tin giao bài. Hủy lịch cũ khi đổi hạn, kiểm tra quyền và chống trùng.
- [CC-17](https://haixuan.atlassian.net/browse/CC-17) · [D11 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897407) chốt phạm vi G0 theo V6. Mục 2 ghi bảy quyết định, mục 4 nêu các điều kiện trước khi thử nghiệm thật. NFR-07 cần hợp đồng API, cấu hình mẫu, phiên bản phụ thuộc và kiểm thử từ môi trường sạch.
- [CC-16](https://haixuan.atlassian.net/browse/CC-16) · [D10 v0.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668085) cụ thể hóa NFR-01 và NFR-06. Xem §4–11 và §15 về quyền dữ liệu, AI Tutor và Judge. §12–14 quy định 50 lượt/người/ngày, 15 lượt/bài lập trình/ngày, 5 lượt/phút, 30 lượt/giờ và một yêu cầu đang xử lý mỗi người. Lỗi hệ thống không trừ lượt học tập. Rà sau 7 ngày và 2–4 tuần từ ngày đầu thí điểm có dùng AI, xử lý ngay sự cố nghiêm trọng. §17 có 42 ca dự kiến, chưa chạy. Dùng dữ liệu giả, không tự chuyển sang cloud hoặc phát sinh chi phí mới.
- [CC-15](https://haixuan.atlassian.net/browse/CC-15) · [D09 v0.1](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7995414) quy định AI-01–04, FR-20, NFR-01 và NFR-06. Ba mẫu quyền (tắt, giới hạn, mở rộng) độc lập với ba chế độ chấm Lab. Máy chủ kiểm tra quyền khi nhận và trước khi trả phản hồi. Đối chiếu §13–14 với TC-01–18 khi triển khai. Các ca này chưa có kết quả chạy trong PR tài liệu.
- [Quy tắc cấu trúc thư mục](repository-structure.md).
- [Thiết kế frontend tham khảo](design/frontend.md).
- [Backend](../backend/README.md).
- [Frontend](../frontend/README.md).
- [Hạ tầng cục bộ](../infrastructure/README.md).
- [Quy ước đóng góp](../CONTRIBUTING.md).

Không lưu tracker công việc, bản tuyên bố hoàn thành hoặc hướng dẫn test lặp ở nhiều service. Khi cần giữ thiết kế nguồn riêng, ghi rõ phạm vi, nguồn và trạng thái review; không coi bản tham khảo là baseline.

Đối chiếu cây mã và tài liệu nội bộ ngày 17/12/2026. Cấu trúc này là quy ước repository được trình review trong PR, không chứng nhận chất lượng sản phẩm.
