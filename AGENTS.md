# CodeChallenging

Đọc [Coding Standards v1.0](docs/coding-standards.md), [CONTRIBUTING](CONTRIBUTING.md) và hướng dẫn thư mục đang sửa. Áp dụng Q01–Q13-A theo [CC-161](https://haixuan.atlassian.net/browse/CC-161).

## Trước khi sửa

- Đọc Jira, AC, phụ thuộc, tài liệu đã duyệt và hợp đồng liên quan. Kiểm tra điều kiện triển khai theo D26. Nêu xung đột ảnh hưởng tính đúng trước khi đổi hành vi.
- Làm trên nhánh riêng từ develop. Gắn mã CC viết hoa ở nhánh, commit và PR. Không ghi thẳng develop hoặc main. Giữ thay đổi của người khác.
- Dùng dữ liệu giả. Không đưa bí mật, mã của người học, test ẩn hay hội thoại vào log, fixture hoặc PR. Tránh dịch vụ trả phí.
- Không tạo lớp rỗng, định dạng hàng loạt hay đổi baseline ngoài phạm vi. Ghi lý do và chi phí của dependency mới. Tách bằng chứng, đề xuất và quyết định.

## Kiểm tra và bàn giao

Từ gốc chạy npm ci --prefix .github/tooling --ignore-scripts, npm --prefix .github/tooling run check và python3 docs/requirements/check_d17.py. Kiểm tra thành phần theo hướng dẫn con. Chạy git diff --check và git diff --cached --check. Sau khi commit, chạy python3 scripts/check-quality.py both --base origin/develop trên HEAD sạch có đủ lịch sử và dependency. Nếu thiếu ref, fetch trước.

Ghi SHA, lệnh, kết quả, giới hạn và bằng chứng theo từng AC. Dùng tiếng Việt, liên kết Jira, Confluence và PR hai chiều. Không tự gửi yêu cầu review, publish, approve hoặc merge nếu chưa được giao. Giữ workflow đã thống nhất.

## Review độc lập

Với PR của `dependabot[bot]`, xác minh tác giả, nguồn cùng repo và đích `develop`. Xem quy trình [cập nhật dependency](CONTRIBUTING.md#cập-nhật-dependency). Chưa áp dụng ngoại lệ mã CC khi chưa được duyệt. Kiểm tra từng gói trong PR nhóm và bằng chứng trên HEAD mới nhất. Không tự merge.

Xưng “tôi”. Kiểm đúng SHA, AC, hợp đồng, lỗi hồi quy và góp ý cũ. FAIL khi có lỗi chặn đã chứng minh, nêu vị trí, ảnh hưởng, cách sửa và ca kiểm lại. BLOCKED nếu thiếu điều kiện xác minh. PASS khi đủ bằng chứng và không có lỗi chặn. Minor cho góp ý ngoài quy ước. Phân biệt PASS và approve, chờ CI hợp lệ trước approve. Khi xử lý yêu cầu review GitHub tự động, bỏ qua draft và PR đã approve. Không quét định kỳ.
