# Runtime chấm bài CC-76

[CC-76](https://haixuan.atlassian.net/browse/CC-76) · [D23 v1.0 §4](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291014) · [D20](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668675) · [E07](../../../backend/contracts/e07/manifest.example.json)

Dùng Linux amd64, Docker với kho image containerd, Python 3.12 và dữ liệu giả. Chạy từ gốc repo.
Đây là bộ thử toolchain. Không đưa mã nộp, test ẩn hoặc dữ liệu thật vào script.

## Dựng từ artifact đã khóa

Dùng bản lưu nội bộ do người dựng xuất bằng lệnh bên dưới. Kiểm SHA-256 của tệp với bản ghi bàn giao trước khi nạp trên máy sạch.
Không lưu tệp tar vào Git. Bản trong target chỉ là bản tạm, cần giữ bản sao trước khi chạy Maven clean.

```sh
python -B infrastructure/docker/runtimes/check_archive.py cc76-images.tar --restore-sha256 cb8448e67893334c18cd9c989d0f08de52aabfcd655456078581d833e25126bd
python infrastructure/docker/runtimes/verify.py --repeat
```

SHA-256 trên áp dụng cho bản xuất từ Docker 28.4.0 tại e57b0cf. Gửi archive qua kênh nội bộ đã duyệt, tách khỏi nguồn kiểm tra checksum.
Một lần xuất tar mới có thể khác checksum dù digest image giữ nguyên. Đối chiếu độc lập trước khi sử dụng bản khác.
Script kiểm checksum, tên, digest và blob trước khi nạp. Nếu tag đã trỏ tới image khác, script dừng.
Sau khi nạp, script kiểm ID và phiên bản thật. Nếu Docker thay đổi cách biểu diễn ID khi nạp, dừng và kiểm tra kho image.
Không thay khóa để vượt kiểm tra. Hai lần dựng E07 dùng cùng archive, cấu hình, commit và bộ mẫu.
Đưa runtimeArtifacts từ [khóa](../../../backend/judging-service/src/main/resources/runtime-lock.json) vào manifest E07.
Hai mã SHA-256 configuration và fixtures dùng nội dung UTF-8 với LF. fixtures chỉ định danh bộ mẫu CC-76, không thay phiên bản test của đề.

## Dựng ứng viên mới

```sh
for target in gcc java python
do
  docker build --platform linux/amd64 --target "$target" -t "cc-runtime-$target:1" infrastructure/docker/runtimes
done
python infrastructure/docker/runtimes/verify.py --candidate
docker image save -o cc76-images.tar cc-runtime-gcc:1 cc-runtime-java:1 cc-runtime-python:1
```

Ubuntu 24.04 được ghim bằng digest. Kho apt cung cấp bản vá tại thời điểm dựng nên build mới có thể khác.
So sánh target/runtime/candidate.json của judging-service với khóa cũ, giữ artifact cũ, tăng version cấu hình khi thay đổi và review trước khi sử dụng.
Không tự ghi đè khóa bằng script. Khi phân phối lại cần kiểm giấy phép và thông báo bản quyền từng gói.

## Cấu hình và kết quả

[Hồ sơ](../../../backend/judging-service/src/main/resources/runtimes.json) chứa argv, tên file và hạn mức theo D23.
C17 và C++20 gọi gcc-13 và g++-13 trực tiếp trên Ubuntu. C thêm -lm cho sqrt với đầu vào lúc chạy.
Java dùng Main không package. Python kiểm cú pháp rồi chạy nguồn với -I -B.
UTF-8, locale C.UTF-8, UTC. Không cài thư viện từ yêu cầu người dùng.

[Fixture](../../../backend/judging-service/src/test/resources/runtime-cases.json) gồm chín trường hợp mỗi ngôn ngữ và một mẫu toán C.
AC và WA cùng nhận 2 3, lần lượt in 5 và 0. CE kiểm lỗi cú pháp, RE kiểm mã thoát và loại lỗi khi thích hợp.
TLE kiểm dừng sau 5 giây thực. UTF8 in Việt, EMPTY đọc EOF, MATH nhận 25 và in 5.
MEMORY yêu cầu 288 MiB trong container 256 MiB. Mã thoát 137 chỉ cho biết tiến trình bị dừng, chưa xác nhận nguyên nhân.
OUTPUT phát đúng 1.048.577 byte hữu hạn. Script đo kích thước, chưa áp dụng quy tắc dừng của sandbox.

Mỗi lượt hoàn tất tạo tệp theo ID trong target/runtime của judging-service. report.json là bản sao lượt hoàn tất gần nhất.
Mỗi dòng kết quả nhận diện bằng ID lượt, ngôn ngữ và tên ca. Dữ liệu gồm image, toolchain, phiên bản Docker,
cấu hình, bộ mẫu, mã thoát, số byte đầu ra và stdout mẫu nhỏ.
Chế độ --repeat chạy hai lần với thư mục và container mới trên cùng Docker, so khóa và mọi dòng kết quả.
Chỉ xác nhận hai lượt khớp khi lệnh kết thúc thành công và in Matched kèm hai ID.
Hai lượt này chưa thay thế hai môi trường sạch E07.

Mặc định, Maven kiểm tra metadata 37 ca đã ghi trong runtime-observed.json từ lượt Docker e044803bc298411d8b3bcfd139ddda60.
CI đọc lại bằng chứng này, không chạy Docker trong test Java.
Trong backend/judging-service, đối chiếu báo cáo mới với RuntimeRegistry bằng lệnh sau.
Có thể thay report.json bằng tệp theo ID để kiểm tra một lượt cụ thể.

```sh
sh ./mvnw -DfailIfNoTests=true -Dcc76.report=target/runtime/report.json verify
```

Docker chạy riêng bước chuẩn bị và chạy, không mạng, không đặc quyền, nguồn giả trong thư mục tạm, lúc chạy chỉ đọc.
Giới hạn 1 CPU là tốc độ cấp CPU, chưa đo tổng CPU 1.000 ms. Giới hạn 64 luồng dùng thử cả lúc chuẩn bị.
Chưa kiểm chứng giới hạn tổng output, toàn bộ vùng ghi, đỉnh bộ nhớ hoặc dọn dẹp khi Worker mất.
Các tên ca là mục tiêu thử, chưa phải verdict của CC-77.

RuntimeRegistry.recordRun kiểm danh tính do Worker cung cấp và ghi một JSON RunEvidence cho từng runId vào luồng riêng của bên gọi.
Mỗi bản ghi chứa cấu hình, image, toolchain, engine và phiên bản test. Bên gọi quản lý đóng luồng và xác nhận lưu bền vững.
Khi ghi lỗi phải hủy lần ghi, không công bố kết quả. UUID trong bộ thử chỉ nhận diện lần chạy mẫu.
Worker phải kiểm tra engine, trạng thái xác minh và ghi tham chiếu cấu hình cùng lần chấm trước khi dùng chính thức.
Khi lệch phiên bản, dừng với lỗi hạ tầng. Không quy thành CE hoặc RE của người học.
CC-77 kiểm Isolate trên VM Linux riêng. CC-85 đối chiếu chấm tích hợp.

## Kiểm tra đường dẫn và bàn giao E07

Từ gốc repo, chạy `python -B infrastructure/docker/runtimes/test_verify.py`.
Test tìm gốc theo `docs/repository-structure.md`, kiểm tra ba tệp đầu vào và gọi cả hai CLI với `--help` mà không cần Docker.
Từ `verify.py`, các thư mục cha lần lượt là `runtimes` (0), `docker` (1), `infrastructure` (2) và gốc repo (3).

- [CC-124](https://haixuan.atlassian.net/browse/CC-124) dựng hai môi trường sạch từ cùng commit và các đầu vào đã khóa.
- [CC-126](https://haixuan.atlassian.net/browse/CC-126) tập hợp manifest, log và báo cáo sai khác vào hồ sơ bàn giao.
- [CC-127](https://haixuan.atlassian.net/browse/CC-127) đối chiếu hành trình nghiệm thu toàn hệ thống.
