# CC-77 · Kiểm chứng sandbox, so sánh đầu ra và tổng hợp điểm chấm

[Jira CC-77](https://haixuan.atlassian.net/browse/CC-77) · FR-07, NFR-02, NFR-04.
Nhánh `feature/CC-77-judging-sandbox` đã đồng bộ develop tại `eec0b9f`. Chỉ dùng mẫu giả.
Chưa đăng ký executor với RabbitMQ, chưa cho phép chạy bài nộp thật.

## Hồ sơ kiểm chứng ngày 31/12/2026

Nguồn là cấu hình máy và kết quả thử cục bộ trên nền develop
`eec0b9f04c22a56bfc5f9462ac8250dd905a4006`. SHA này chưa bao gồm mã CC-77.
Đã đối chiếu SHA-256 của cả tám tệp Java trên VM với bản làm việc Windows.
Các tệp Java gửi sang VM giữ CRLF. Khi đối chiếu với blob LF của Git, đổi LF sang
CRLF trước khi tính SHA-256 để so với `linux-isolate.txt`.
Đây là bằng chứng tự kiểm, chưa có xác nhận độc lập của Reviewer.

| Phạm vi | Bằng chứng và cách đọc |
| --- | --- |
| Máy chủ | [Hyper-V](hyper-v.json) trích từ Get-VM, Get-VHD và Get-VMFirmware. RAM khởi động 2048 MiB, tối đa 3072 MiB, VHDX động 30 GiB. InitialState ghi trước khi bật VM. |
| Máy khách | [Linux và Isolate](linux-isolate.txt) ghi lần lượt thời điểm UTC, OS, kernel, vCPU, cgroup, swap, trạng thái dịch vụ, phiên bản, UID, quota và SHA-256 tệp gốc. |
| Runtime | [Hồ sơ bốn ngôn ngữ](runtime-profiles.txt) gồm image ID, tên nguồn, lệnh chuẩn bị và lệnh chạy. Ba SHA-256 cuối đã chuẩn hóa LF để so với DockerFixtureIT. Image ID không chứng minh nội dung rootfs sau giải nén. |
| AC1 | [Danh sách ca Surefire](test-cases.txt) gồm 23 ca unit và 4 ca Docker. [Trích Maven verify](maven-docker.log.txt) gồm thêm 3 ca Spring và metrics, tổng 30 ca. |
| AC2 | [Kết quả Isolate](isolate-runs.log.txt) gồm 28 mẫu CC-76, 5 mẫu Python bổ sung và 4 lượt chấm hai test. [Giới hạn thời gian thực](wall-time.log.txt) dùng chương trình ngủ 7 giây trên cả bốn runtime. Cả bốn trả TLE với tín hiệu WALL sau 5100–5101 ms. |
| AC3 | [Ngắt JVM và thu hồi](recovery.log.txt). FileAlreadyExistsException là kết quả mong đợi khi cấp lại quá sớm. Sau thu hồi, NET đạt AC. Dòng cuối kiểm số thư mục attempt, box và tiến trình của hai UID. |

Các log VM ghi số đo do bộ chấm trả về. Trình thử Smoke cục bộ chạy một test
PARTIAL, điểm tối đa 10, TOKEN, stdin `2 3` kèm LF, đáp án `5`. CE xảy ra khi
chuẩn bị nên không có số đo chạy test. Bốn dòng cuối trước cleanup do
DockerFixtureIT chạy trực tiếp trên VM, mỗi dòng có hai verdict AC rồi WA.
Các mẫu NET, DISK, WALL, MARK, CLEAN kiểm lần lượt mạng và rlimit, quota,
thời gian thực, tạo tệp tạm và xác nhận tệp biến mất ở lần chạy kế tiếp.

### Cấu hình áp dụng trong lần thử

Theo [Judge.java](../../../backend/judging-service/src/main/java/com/codechallenge/judging/judging_service/execution/Judge.java)
và [IsolateSandbox.java](../../../backend/judging-service/src/main/java/com/codechallenge/judging/judging_service/execution/IsolateSandbox.java).

| Giới hạn | Chuẩn bị | Mỗi test |
| --- | ---: | ---: |
| CPU | 10 s | 1 s |
| Thời gian thực | 15 s | 5 s |
| Bộ nhớ nhóm | 512 MiB | 256 MiB |
| Tổng stdout và stderr | 1 MiB | 1 MiB |
| Tiến trình hoặc luồng | 64 | 64 |
| Tệp tạm | 128 MiB | 64 MiB |
| Tệp mở | 128 | 128 |
| Inode theo quota | 4096 | 4096 |

Đây là tham số thử. Theo D23, trần CPU, tệp, đầu ra, tiến trình và tệp mở
khi chuẩn bị vẫn cần kiểm chứng riêng. NET chỉ đọc rlimit, chưa thử tạo đến
ngưỡng. Chưa lưu metadata Isolate thô cho từng lần biên dịch, log chạy song
song hoặc bộ dựng hai VM sạch. Trình thử Smoke và các mẫu bổ sung nằm trên VM.
Không dùng các log này để kết luận đã đạt E07 hay phục hồi toàn hệ thống.

## Phạm vi và căn cứ

- AC1. `OutputRule` theo [D08 §3](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7897309).
  EXACT chỉ đổi CRLF thành LF. TOKEN tách khoảng trắng ASCII. NUMERIC dùng chỉ số từ 1.
  Giới hạn thử cục bộ 256 ký tự mỗi token số và trị tuyệt đối scale tối đa 1024 để chặn
  phép tính quá lớn. Cần thống nhất miền số với [CC-66](https://haixuan.atlassian.net/browse/CC-66)
  trước khi chấm thật. Dữ liệu chuẩn sai làm mất hiệu lực cả lần chấm.
- AC2. `Judge` giữ điểm dạng phân số, thứ tự test và ngân sách theo
  [D23 §4–6](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291014).
  Một Sandbox cho một attempt, một lần chuẩn bị và môi trường riêng cho mỗi test.
  Chỉ truyền stdin cho executor. Không truyền đáp án chuẩn hoặc quyền DB.
- AC3. `close` dọn attempt. Slot có dấu tồn dư không được cấp lại.
  [D22](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8257903) và
  [D26 G02](https://haixuan.atlassian.net/wiki/spaces/CC/pages/7668904) yêu cầu
  Submission xác thực generation và lease khi nhận kết quả. Đồng hồ cục bộ không thay được bước này.

## Tái lập Docker Desktop

Dùng JDK 21, Linux amd64, cgroup v2, các image đã khóa của
[CC-76, PR 93](https://github.com/nguyenxuanhai-arch/CodeChallenging/pull/93).
Từ thư mục backend/judging-service, PowerShell, khi commit CC-76 đã có trong kho local:

```powershell
$ref = 'a719dc65ebb6a50539235d4f9db70088e973884d'
$dir = 'target/cc76'
New-Item -ItemType Directory -Force $dir | Out-Null
git -C ../.. archive --format=zip --output=backend/judging-service/target/cc76/runtime.zip $ref backend/judging-service/src/main/resources/runtimes.json backend/judging-service/src/main/resources/runtime-lock.json backend/judging-service/src/test/resources/runtime-cases.json infrastructure/docker/runtimes/verify.py
Expand-Archive "$dir/runtime.zip" $dir -Force
python "$dir/infrastructure/docker/runtimes/verify.py"
.\mvnw.cmd "-DfailIfNoTests=true" "-Dtest=*Test,*Tests,DockerFixtureIT" "-Dcc76.service=target/cc76/backend/judging-service" verify
docker ps -a --filter name=cc77-
```

Không chạy clean giữa lúc giải nén và lúc chạy test. Không lấy script từ PR chưa tin cậy.
Nếu checkout đã có đủ bộ mẫu đúng digest thì có thể bỏ bước giải nén và tham số cc76.service.
Lệnh verify mặc định chỉ chạy unit test và test Spring của module. DockerFixtureIT chạy tường minh.

Mỗi ngôn ngữ C, CPP, JAVA, PYTHON dùng mẫu cộng hai số. Test đầu nhập 2 và 3, mong đợi 5.
Test sau nhập 1 và 2, cố ý đặt đáp án 4. Kỳ vọng AC rồi WA, PARTIAL đạt 5/10, không còn container.
Đọc cpu.stat và memory.peak của container có tính cả trình điều phối mẫu. Thời gian Docker chỉ
để chẩn đoán. CPU quota Docker không chứng minh trần tổng CPU. Mount ghi lúc chuẩn bị chỉ dùng
với mã mẫu đã khóa. Không cấp Docker socket cho Worker.

## Điều kiện trước khi tích hợp Isolate

[D23 v1.0 được Hải Nguyễn Xuân duyệt ngày 25/12/2026](https://haixuan.atlassian.net/wiki/spaces/CC/pages/8291014)
là căn cứ thiết kế. [Manual của nhóm Isolate](https://www.ucw.cz/isolate/isolate.1.html)
mô tả cgroup, quota và metadata. Cả hai nguồn không chứng minh hành vi trên VM thực.

Trên VM Linux riêng phải kiểm chứng cgroup v2, quota filesystem, không swap, giới hạn quyền
và Isolate v2.6. Chỉ dùng rootfs sạch đã xác minh từ từng digest CC-76, chỉ đọc, không chứa
credential. Tạo sẵn thư mục slots riêng cho Worker. Thêm tham số
`-Dcc77.isolateRoot=/opt/cc77` vào lần chạy Maven tường minh trên Linux để chọn Isolate.
Test tìm rootfs tại `/opt/cc77/<digest hex>` và dùng slot 0. Không chạy song song trên cùng slot.
Không sử dụng thư mục gốc của host làm rootfs. Trước khi chạy, xác nhận mount ext4 có usrquota,
isolate.service hoạt động và UID của box không được dùng bởi tài khoản khác.

Nếu vượt output mà thiếu báo cáo cuối, trả SYSTEM_ERROR. Trên Linux, cùng lệnh verify
với `-Dcc77.isolateRoot=/opt/cc77` chạy thêm bảy mẫu mỗi ngôn ngữ trước ca hai test.
Mẫu vòng lặp phải đạt ngưỡng CPU. Phép cộng ngắn có thể đo được 0 ms do độ phân giải
của Isolate, nhưng báo cáo vẫn phải có trường thời gian.

## Thu hồi slot và ranh giới với CC-68

Mỗi slot giữ khóa hệ điều hành trên tệp rỗng `slot-N.lock` bên ngoài thư mục attempt.
Không xóa tệp khóa khi dọn. Khi JVM chết, khóa được nhả nhưng thư mục cũ vẫn chặn cấp mới.
Chỉ gọi `IsolateSandbox.recover` sau khi bên điều phối đã xác nhận attempt cũ được phép
thu hồi. Truyền UID từ cấu hình Isolate của máy chuyên dụng, với /proc hiển thị đầy đủ.
Hàm từ chối slot bận, sai UUID hoặc còn tiến trình của UID đó. Sau khi Isolate cleanup
thành công mới xóa dữ liệu attempt. Nếu mất dấu attempt, cần kiểm tra thủ công.

Trên VM thử với slot 0, UID 60000 và lớp test đã biên dịch, dùng lệnh sau để thử khóa.
`digest` là 64 ký tự hex của image Python đã xác minh.

```bash
probe=com.codechallenge.judging.judging_service.execution.SlotRecoveryProbe
java -cp target/classes:target/test-classes "$probe" "$(cat /proc/sys/kernel/random/uuid)" fresh "$digest"
```

Sau khi ngắt JVM trên fixture riêng, xác minh attempt bị bỏ và UID đã hết tiến trình.
Chạy lại lệnh với UUID của attempt đã ghi nhận trước khi ngắt và thay `fresh` bằng
`recover`. Chỉ dùng probe trên VM thử độc lập. Probe kiểm tra từ chối UUID sai, UID bận,
khóa cùng JVM và khác JVM, sau đó kiểm tra cấp lại và dọn slot.

[CC-68](https://haixuan.atlassian.net/browse/CC-68) phụ trách consumer, xác thực với
các dịch vụ, đối soát lease và quyết định gọi thu hồi. CC-77 không tự nhận job hay cấp lease.

## Kiểm chứng cục bộ ngày 31/12/2026

Hyper-V thế hệ 2, 2 vCPU, RAM động 2–3 GiB, Ubuntu 24.04.5, kernel 6.8.0-155-generic,
không swap, cgroup v2, OpenJDK 21.0.13.1. Dùng [Isolate v2.6](https://github.com/ioi/isolate/tree/19ec4bd3fac386ae4cb95a7d43d8188710154661)
và ba rootfs từ Docker local theo image ID của CC-76 tại a719dc6. Tệp cấu hình Isolate cần LF.
Kernel thử cần linux-modules-extra để hỗ trợ quota_v2.

Chạy trực tiếp bốn lớp Java của package execution bằng trình thử Smoke trên VM, một slot,
không qua broker. Với mỗi ngôn ngữ C, CPP, JAVA, PYTHON, dùng mẫu AC, WA, CE, RE, TLE,
OUTPUT và MEMORY của CC-76. Cả 28 lượt khớp verdict, trong đó OUTPUT trả RE và MEMORY trả MLE.
Khi xác nhận vượt tổng output, Worker gửi SIGTERM cho Isolate. Tín hiệu đơn lẻ thiếu số đo
không đủ kết luận RE. Mẫu Python bổ sung xác nhận chỉ có loopback, RLIMIT_NPROC 64,
RLIMIT_NOFILE 128, EDQUOT khi ghi vượt 64 MiB qua hai tệp, timeout WALL khi ngủ 7 giây
và tệp tạm không tồn tại ở lần chạy mới.

Ngắt JVM giữa ca WALL làm lần chạy sau bị từ chối vì slot còn dấu attempt.
Đã kiểm tra UID box hết tiến trình, thu hồi thủ công và chạy lại ca mạng thành công.
Sau khi khởi động lại VM, dịch vụ Isolate và quota hoạt động, cả bốn ngôn ngữ
đều chạy lại ca AC thành công. Khi slot 1 chạy WALL, slot 0 hoàn tất NET (AC)
trước khi slot 1 kết thúc (TLE sau 5.101 giây). Cả hai slot và box đều được dọn.

Sau khi bổ sung khóa, đã ngắt lại JVM giữa ca WALL. Cấp mới trực tiếp bị từ chối.
Sau khi UID hết tiến trình, SlotRecoveryProbe đã kiểm tra các nhánh từ chối, thu hồi
đúng attempt và cấp lại slot. NET chạy lại đạt AC. Chạy trực tiếp phương thức test
DockerFixtureIT trên VM với Isolate, đủ 28 mẫu và bốn ca hai test cho kết quả AC rồi WA,
điểm 10/2. Không còn box, tiến trình UID 60000/60001 hoặc thư mục attempt.

Chưa có supervisor tự đối soát lease khi JVM chết. Chưa thử trên hai môi trường
sạch. Đây là bằng chứng thành phần, chưa hoàn thành toàn bộ E02/E04/E07.

## Kết nối Worker

Trên Linux dùng cgroup v2, bật `judging.consumer.enabled` và
`judging.worker.execution-enabled`. Trỏ `judging.worker.runtime-root` vào
thư mục chứa các runtime đã được kiểm digest theo CC-76, giải nén theo tên
digest và chỉ cho Worker quyền đọc. Đặt `judging.worker.slot-root` vào thư
mục ghi riêng. Dùng box ID duy nhất cho mỗi process Isolate trên cùng máy.
Nếu cấu hình `judging.worker.box-uid`, dùng UID thực của box ID theo cấu hình
Isolate. Worker chỉ tự thu hồi slot khi đúng attempt, Submission xác nhận
lease cũ và không còn process chạy với UID của box.

Cùng attempt và generation dùng cùng operation ID và payload đã lưu để
gửi lại. Bảng kết quả Worker lưu mã test và số đo, không lưu mã nguồn, input
hay expected output. Submission tiếp tục tính điểm có hiệu lực.

`JudgingIntegrationTests` dùng ba dịch vụ HTTPS, RabbitMQ và PostgreSQL
thật. Test thay runtime bằng sandbox kiểm thử có kết quả xác định để kiểm
claim, snapshot, đọc source/test, định dạng kết quả và retry gửi. Lệnh thử
Isolate trên Linux ở phần trên kiểm thực thi và dọn vùng chạy.

Kết quả cuối ngày 31/12/2026 với Worker thật, Isolate cgroup v2, giới hạn
tiến trình và tệp mở, cùng ca tự thu hồi slot sau SIGKILL nằm trong
[hồ sơ tích hợp Isolate Worker](isolate-worker-e2e.md).
