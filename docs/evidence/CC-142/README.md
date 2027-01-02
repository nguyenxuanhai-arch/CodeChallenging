# CC-142 · Phần tối thiểu để kiểm thử nộp Lab

Triển khai cục bộ kèm [CC-141](../CC-141/README.md), ngày 01/01/2027, cùng nhánh `feature/CC-141-lab-assignment`, nền develop `96963aa`. Chưa hoàn thành toàn bộ [CC-142](https://haixuan.atlassian.net/browse/CC-142).

## Đầu ra riêng

- Learning nhận PUT `/internal/v1/learning/labs/{lab}/grade-operations/{operation}` từ Submission bằng workload `grade-operation:register`. Auth không cấp `submission:admission` qua client_credentials. Admission vẫn cần delegation chứa người nộp và phiên hiện hành.
- Lưu operation ID, Lab ID, fingerprint, danh sách receipt ID đã dành trước và trạng thái PENDING bền vững. Retry đúng đầu vào trả cùng kết quả; đổi đầu vào hoặc Lab với cùng operation trả 409. Không yêu cầu receipt đã commit trước khi đăng ký.
- Submission sử dụng scope mới trong bước đăng ký đã có của CC-67. Gửi mã qua Gateway tạo biên nhận thật ở Submission và PENDING tương ứng ở Learning. Nộp muộn được nhận để luyện với `eligibleForGrade=false`; người ngoài không đọc biên nhận.

Mã thuộc CC-142 trong thay đổi chung: `LabInput.GradeInput`, `Labs.register`, method `LabController.register`, bảng `lab_grade_operation` trong migration V2 (đã có comment riêng), scope Auth và lời gọi `Peers.register` của Submission; schema grade-operation trong lab-internal.openapi.json; ca kiểm có tiền tố CC-142 trong verifier HTTPS.

## Bằng chứng và phần còn lại

[Ca HTTPS riêng](e2e.json), [kết quả tổng hợp](../CC-141/verification.json) và `LabHttpTests.cc142ReservedReceiptsRemainPendingAndRejectChangedReplay` kiểm đăng ký bằng ID dành trước, retry/mismatch, cả ba mode nộp thật, nộp muộn, scope và thu hồi quyền. DB restore giữ cả bốn PENDING của ba lượt đúng hạn và một lượt muộn.

PENDING không tự hết hạn và chưa có luồng RESOLVED. Chưa triển khai đối soát resultVersion/sourceSeq, tính điểm cao nhất đúng hạn, xử lý hòa điểm, phiên bản bảng điểm, duyệt/công bố, export hoặc hợp đồng khóa công bố hoàn chỉnh. Không dùng bảng tối thiểu này để công bố điểm. Đánh giá phần còn lại theo AC gốc của CC-142, D15 và D22 khi triển khai tiếp.

Nguồn nghiệp vụ và mức xác thực xem [CC-141](../CC-141/README.md#nguồn-và-giới-hạn-xác-thực). Cơ chế PENDING dựa trên D21/D22 bản đã công bố do Hải Nguyễn Xuân duy trì trên Confluence tháng 12/2026; kết quả kiểm chứng cục bộ là bằng chứng triển khai, không phải nghiệm thu toàn issue hoặc benchmark. SHA, Draft PR, CI và bằng chứng bàn giao được liên kết trên Jira; chưa nghiệm thu toàn bộ CC-142 hoặc chuyển Done.
