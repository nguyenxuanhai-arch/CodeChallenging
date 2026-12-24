# D18 — Baseline yêu cầu MVP 1.0

[CC-24](https://haixuan.atlassian.net/browse/CC-24) · [D18 v1.0](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8323260) · [D04 QĐ-09/TĐ-07](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7176229).

Hải Nguyễn Xuân duyệt Q1–Q5 phương án A ngày 24/12/2026. Giữ V6, 32 yêu cầu và 69 mã ca D17 v1.1; 48 mã cũ vẫn tra hai chiều. Chỉ mục bổ sung 87 dòng gồm 6 ca D08, 18 ca D09, 42 ca D10, 8 hồ sơ D14 và 13 AC D15; có trùng phạm vi, không cộng thành 156 ca độc lập. TC-36 ở 40/50 khác AC-H1 ở 49/50. Không đổi hạn mức hoặc hành vi.

- [Checklist bổ sung](CC-24_D18_Checklist_1.0.csv) dẫn điều kiện, kỳ vọng, Jira và nguồn; tất cả chưa chạy.
- Chạy `python3 docs/requirements/check_d17.py` (6/6), `python3 docs/requirements/check_d18.py` (3/3) và `node docs/design/regression.cjs` (17/17) trên bản tệp kiểm chứng. Kiểm tra tài liệu/prototype DOM giả, không chạy sản phẩm.
- D17: 160 Jira, 26 Epic, 47 Story, 87 Task; 134 quan hệ cha, 313 Blocks, 89 Relates. Không chu trình.
- D16 và D17 đã PASS, PR #14 và #15 đã merge. [Review D18 v1.0 tại CC-24 #10095](https://haixuan.atlassian.net/browse/CC-24?focusedCommentId=10095) xác nhận AC1–AC3 đạt ở phạm vi hồ sơ baseline sau khi sửa F02. D10 v0.2 đã được đối chiếu trong D18.
- [CC-3](https://haixuan.atlassian.net/browse/CC-3) đang `In Progress`, cần xử lý góp ý trước khi nghiệm thu Epic theo [hồ sơ bàn giao G03](https://haixuan.atlassian.net/wiki/spaces/CC/pages/6029621).
- Confluence giữ đặc tả, Jira quản lý AC/bằng chứng, GitHub develop quản lý phiên bản. Main chỉ nhận PR phát hành riêng. OPEN-01–09 theo D10/D11, không mở lớp thật hoặc phát sinh chi phí trước điều kiện.
