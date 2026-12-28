# Frontend

Áp dụng [quy định gốc](../AGENTS.md) và Q05–13. Giữ JavaScript, page ghép feature, hook quản lý request và hủy phản hồi cũ, component hiển thị. Không import sâu giữa feature. Kiểm schema tại biên HTTP. Xóa state riêng theo phiên. Không đưa token vào URL. Phân biệt dữ liệu mẫu và API thật.

Từ gốc chạy npm ci --prefix frontend --ignore-scripts và python3 scripts/check-quality.py web. Sau commit chạy thêm python3 scripts/check-quality.py web --base origin/develop. Trong frontend chạy npm run lint -- src/pages/ExerciseList.test.js và npm run format:check -- src/pages/ExerciseList.test.js với đường dẫn thay bằng tệp cần kiểm. Chạy npm test -- --watchAll=false --runInBand và npm run build.

Kiểm hành vi thấy được bằng React Testing Library. Chọn ca loading, rỗng, lỗi, thử lại, bàn phím, đổi tài khoản và phản hồi đến muộn theo phạm vi. Không dùng zero test hay build xanh để chứng minh quyền backend.
