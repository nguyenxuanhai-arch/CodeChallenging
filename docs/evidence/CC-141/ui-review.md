# CC-141 · Kiểm tra giao diện trước bàn giao

Ngày 01/01/2027. Phạm vi: LabPage, LabWizard, labApi, CSS Lab và các điểm ghép App/Classroom. Đối chiếu Web Interface Guidelines của Vercel Labs, bản ghim commit 434b7f91364665f2f733b310ec54809bf8f37937 trong skill local; đây là hướng dẫn kỹ thuật giao diện, không thay AC hay kiểm định truy cập độc lập.

- frontend/src/features/labs/LabWizard.js:105 · Lỗi cấu hình chuyển về đúng bước và focus trường do máy chủ chỉ ra. Form có label/name, tự hoàn thành tắt ở cấp form, khóa thao tác khi request đang chạy và trạng thái xử lý có aria-busy. Có cảnh báo rời trang và xác nhận bỏ phần chưa lưu khi đóng wizard.
- frontend/src/pages/LabPage.js:27 · Request theo phiên/lớp có AbortController; đổi phiên bỏ workspace cũ. Kiểm thử RTL bao gồm phản hồi cũ đến muộn, lỗi/thử lại, quyền sinh viên và tải lại nháp vừa lưu sau khi đóng.
- frontend/src/pages/LabPage.css:133 · Focus hiển thị rõ cho button/summary; form dùng điều khiển native, có skip link. Không thêm animation.
- frontend/src/pages/LabPage.css:138 · Mobile một cột, summary không còn sticky; đo viewport 390 và scrollWidth 390 trên danh sách thật. Desktop 1440 kiểm bố cục hai cột. Nội dung đề và ID dài có wrap/scroll trong phạm vi riêng.
- frontend/src/features/labs/LabWizard.js:13 · Xem trước và danh sách định dạng ngày bằng Intl theo múi giờ Lab. Bộ chọn hiện hỗ trợ Việt Nam và UTC. Không phụ thuộc múi giờ thiết bị cho hai lựa chọn này.

Đã đi qua luồng trên Chromium: đăng nhập giảng viên giả, lớp → Lab, chọn đề từ catalog thật, lưu nháp, rời/mở lại, chọn người nhận, SUBTASK và điểm nhóm, tắt AI, lịch và giao Lab thành công. Browser dùng HTTP loopback proxy sang Gateway HTTPS; refresh Secure cookie qua tải lại cả document chưa được coi là bằng chứng trong cấu hình này. Sau sửa nhỏ về format ngày/khoảng cách, kiểm schema và tự tải lại danh sách nháp, đã chạy lại RTL, lint/format và build; kết quả publish trên browser được ghi trước các sửa nhỏ đó.

Không có vấn đề chặn đã xác định trong phạm vi Lab sau các sửa nêu trên. Chưa kiểm bằng screen reader thật, Safari/WebKit hoặc thiết bị mobile vật lý; không gán chứng nhận WCAG từ lint hay một lần chạy Chromium.
