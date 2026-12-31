# CC-76 · Môi trường chạy bài và bằng chứng kiểm thử

[CC-76](https://haixuan.atlassian.net/browse/CC-76) · [PR #93](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/93) · FR-07, NFR-02, NFR-07

## Khi người học nộp bài

Người học chọn ngôn ngữ và gửi mã. Worker chọn hồ sơ theo phiên bản cấu hình của bài.
Người học không truyền lệnh biên dịch, đường dẫn hoặc giới hạn máy.
Ví dụ với bài tính tổng, đầu vào `2 3` có đáp án `5`. Chương trình in `0` vẫn có thể thoát thành công.
Bộ so đáp án của CC-77 mới quyết định đúng sai. Một lỗi cài đặt compiler phải dừng chấm và chuyển xử lý hạ tầng, tránh trừ điểm người học.

Khi cần giải trình, tra theo `runId` để biết chương trình đã dùng image, compiler, lệnh, hạn mức, engine và bộ test nào.
Chấm lại phải giữ được dấu vết lượt trước. Không suy ra phiên bản cũ từ tag hiện tại.
[RuntimeRegistry](../../../backend/judging-service/src/main/java/com/codechallenge/judging/judging_service/runtime/RuntimeRegistry.java)
kiểm danh tính thực do Worker cung cấp trước khi ghi JSON. Nếu ghi lỗi, bên gọi phải hủy lần ghi và chưa công bố điểm.
Việc gắn ID thật, lưu bền vững và xử lý kết quả đến muộn thuộc tích hợp Worker với Submission.

## Đối chiếu nghiệm thu

| Tiêu chí | Bằng chứng và giới hạn |
| --- | --- |
| AC1 · Mẫu bốn ngôn ngữ | [Nguồn giả](../../../backend/judging-service/src/test/resources/runtime-cases.json) gồm 10 mẫu C và 9 mẫu mỗi ngôn ngữ còn lại. Hai lượt đều đạt 37 kỳ vọng. |
| AC2 · Phiên bản từng lượt | 74 runId khác nhau. [Test Java](../../../backend/judging-service/src/test/java/com/codechallenge/judging/judging_service/runtime/RuntimeRegistryTest.java) ghi và đọc lại metadata, từ chối sai image và truyền lỗi ghi. Chưa kiểm DB nghiệp vụ. |
| AC3 · Tái lập | [Hướng dẫn khôi phục](../../../infrastructure/docker/runtimes/README.md) kiểm archive trước khi nạp. Đã kiểm 3 index và 24 blob, nạp lại trên cùng Docker host. |
| AC4 · Cấu hình thật | [Hồ sơ lệnh](../../../backend/judging-service/src/main/resources/runtimes.json) dùng C17, C++20 với GCC/G++ 13.3.0, OpenJDK 21.0.13.1, CPython 3.12.3. C thêm `-lm` để chạy sqrt, đầu vào 25 cho ra 5. |
| AC5 · Khóa E07 | [Khóa](../../../backend/judging-service/src/main/resources/runtime-lock.json) giữ digest image, cấu hình và mẫu. Bộ mẫu CC-76 không thay thế phiên bản test thật của đề. Cần hai môi trường sạch cho E07 toàn hệ thống. |

## Kết quả quan sát ngày 31/12/2026

Nhóm triển khai CC-76 chạy [verify.py](../../../infrastructure/docker/runtimes/verify.py) trên Docker Desktop 28.4.0, Linux amd64, Ubuntu 24.04.
Mã chạy từ cây làm việc trên e57b0cf, sau đó ghi thành [fe254f5](https://github.com/nguyenxuanhai-arch/CodeChallenging/commit/fe254f53a16630e9c452cd8c8bfbbb045ed7afa1).
Hai báo cáo [A](e044803bc298411d8b3bcfd139ddda60.json) và [B](b03d236590ba4e5eb3eecac6c3b14f50.json) lưu thời gian UTC và từng kết quả.
Ví dụ trong B, runId `1f6f49ed-b345-4a8c-a0b3-4773d2166703` chạy C, chuẩn bị và chạy đều thoát 0, stdout là 5 kèm xuống dòng.

| Mẫu | Kỳ vọng và quan sát ở cả A và B |
| --- | --- |
| AC, WA | Cùng đầu vào 2 3, lần lượt in 5 và 0. Cả hai thoát 0. |
| CE, RE | CE dừng ở bước chuẩn bị với mã 1. RE thoát 7 ở C/C++, 1 ở Java/Python. |
| TLE | Lệnh timeout dừng sau ngưỡng 5 giây thực, mã 124. Chưa đo tổng CPU cả nhóm. |
| MEMORY | Yêu cầu 288 MiB trong 256 MiB. Java báo OutOfMemoryError, ba ngôn ngữ còn lại thoát 137. Mã 137 chưa chứng minh MLE. |
| OUTPUT | Đo được 1.048.577 byte, vượt 1 MiB một byte. Chưa kiểm cơ chế dừng của Isolate. |
| UTF8, EMPTY | In Việt kèm xuống dòng, đọc EOF trả false. |

Từ gốc repo, kiểm tra lại bằng chứng mà không cần archive bằng các lệnh sau.

```sh
cd infrastructure/docker/runtimes
python -B -c "import json,pathlib,verify; a,b=sorted(pathlib.Path('../../../docs/evidence/CC-76').glob('*.json')); verify.compare(json.loads(a.read_bytes()),json.loads(b.read_bytes()))"
cd ../../../backend/judging-service
sh ./mvnw -DfailIfNoTests=true -Dcc76.report=../../docs/evidence/CC-76/b03d236590ba4e5eb3eecac6c3b14f50.json verify
```

## Nguồn và mức xác minh

Chủ đề tài Hải Nguyễn Xuân duyệt [V6 §8.4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/5931009) ngày 23/12/2026 và
[D23 v1.0 §4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291014) ngày 25/12/2026 trên Confluence.
[D20](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) quy định phiên bản cấu hình, [D17](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257649) truy vết E07.
Đây là căn cứ thiết kế nội bộ. Báo cáo A/B là dữ liệu tự kiểm của nhóm triển khai, chưa có xác nhận độc lập.
GitHub lưu bằng chứng dữ liệu giả. Muốn chạy lại Docker cần nhận archive qua kênh nội bộ và kiểm checksum theo hướng dẫn trên.
