# Backend

Áp dụng [quy định gốc](../AGENTS.md) và Q01–04, Q08–13. Giữ package Java gốc, nhóm nghiệp vụ, inject qua constructor. Dùng DTO có danh sách trường được phép. Không xuất entity hoặc import mã nội bộ dịch vụ khác. Giao dịch và migration thuộc chủ DB.

Dùng D21 và backend/contracts làm chuẩn. Kiểm quyền ở service, không tin role do client gửi. Opaque token và introspection theo D25. Không dùng JWT cũ để cấp quyền v1. Ghi outbox cùng giao dịch, kiểm gửi trùng và revision cũ nếu thay đổi sự kiện.

Cấu hình và mẫu thử nằm ở [tools/java-quality](../tools/java-quality/), ngoài các service. Từ gốc chạy python3 scripts/check-quality.py java và npm --prefix .github/tooling run check:contracts. Sau commit thêm --base origin/develop cho lần kiểm Java trên diff. Trong từng module ảnh hưởng, dùng JDK 21 và sh ./mvnw -DfailIfNoTests=true verify (Windows dùng mvnw.cmd) với DB thử tách biệt. Ghi tên, số ca và môi trường. Kiểm quyền khác chủ, thu hồi và lỗi phụ thuộc theo phạm vi. Khi chạm DB phải thử cài sạch, nâng từ bản trước và phục hồi. Không nghiệm thu nghiệp vụ từ contextLoads.
