# Tra cứu đề bài

[CC-64](https://haixuan.atlassian.net/browse/CC-64) · FR-03, FR-04, NFR-01 · [D20 §4.2](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [D21](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8290888) · [OpenAPI](../contracts/http/v1/public.openapi.json)

## Chạy trong môi trường thử

Theo [cấu hình backend chung](../README.md#khởi-động-từ-intellij), dùng PostgreSQL UTF-8 có ICU. Chuẩn bị schema `problem_v1` thuộc role Problem trước khi Flyway chạy. Giữ `IDENTITY_PROBLEM_SECRET` đồng bộ với Auth. Cấp `PROBLEM_CURSOR_SECRET` độc lập cho Problem, ít nhất 32 ký tự và đồng nhất giữa các replica. Đổi khóa làm mất hiệu lực cursor cũ. Gateway chỉ mở hai GET của danh mục, định tuyến qua Eureka.

## Quyết định CC-64

- Q1. Chi tiết luôn trả `limits.timeLimitMs` và `limits.memoryLimitMiB`. Client dùng schema đóng 1.0.0 phải cập nhật trước khi nhận response mới.
- Q2, Q5. Category ánh xạ thành topic. Mỗi phiên bản có nhiều topic và tag. Tìm chuỗi con theo tiêu đề, tên topic hoặc tag, bỏ dấu tiếng Việt và gom khoảng trắng. Ký tự % và _ có nghĩa đen.
- Q3. User sở hữu tiến độ. `ProgressReader` cần ảnh chụp đầy đủ đúng người trước khi lọc và phân trang. Solved ưu tiên hơn Attempted. Khi chưa có provider CC-69, request đã xác thực có `myStatus` nhận 503. Khách nhận 401. Không tổng hợp từ dữ liệu chấm tại Problem.
- Q4. Khách chỉ xem bản hiện hành công khai. `VersionAccess` phải xác nhận lại đúng người, đề và phiên bản cho quyền lớp hoặc lịch sử. Khi chưa có nguồn xác nhận, trả 404. Bản chưa công bố không được cấp qua đường này.
- Q6. Mặc định theo thời điểm công bố giảm dần, khóa phụ là ID tăng dần. Cursor gắn người gọi, bộ lọc, sort và limit. Đọc lại quyền tại mỗi trang. Dữ liệu có thể thay đổi giữa hai lần đọc.
- Q7, Q8. CC-66 phải chép cặp mẫu được công khai từ bộ test đã khóa vào `public_example` trước khi công bố trong cùng giao dịch. Giữ ID bộ test để truy vết. Chưa có bảng bộ test của CC-66 để xác minh nguồn bằng FK. Không ghi test ẩn vào bảng mẫu. Đặt `published_at` sau khi gắn nhãn và ví dụ, rồi chuyển con trỏ hiện hành. Trigger chặn sửa hoặc xóa dữ liệu đã công bố.

## Kiểm tra

Lệnh `python infrastructure/docker/platform/platform_stack.py build` tự tạo DB thử riêng cho Problem và kiểm tra báo cáo CatalogTests. Khi chạy riêng module, chỉ dùng DB giả loopback tên `problem_test` hoặc `service_test`. Đặt `SPRING_DATASOURCE_URL` dạng `jdbc:postgresql://127.0.0.1:PORT/problem_test`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` và `EUREKA_CLIENT_ENABLED=false`. Từ module chạy `mvnw.cmd -B -ntp -DfailIfNoTests=true verify`. Kiểm tra báo cáo CatalogTests vì các ca DB bị bỏ qua nếu URL sai phạm vi. Mỗi lần chạy tạo schema ngẫu nhiên trong DB dùng một lần.

AC1 kiểm tra phối hợp lọc, thứ tự, cursor và trạng thái giả. AC2 kiểm tra quyền bị thu hồi, bản nháp, sai phiên bản và trường nội bộ. AC3 kiểm tra ví dụ theo thứ tự, ngôn ngữ, giới hạn và phiên bản. MockMvc dùng biên định danh và tiến độ giả. Kiểm tra riêng HTTPS và tích hợp nguồn thật trước nghiệm thu.

Dùng Flyway Core và module PostgreSQL theo BOM Spring Boot giống User Service để quản lý phiên bản SQL. [Flyway OSS của Redgate](https://github.com/flyway/flyway) dùng Apache-2.0 cho các module nguồn mở này, không cần dịch vụ trả phí. Khi thay công cụ phải lưu lịch sử migration và kiểm thử phục hồi trước khi bỏ dependency. Không chạy clean trên DB dùng chung.
