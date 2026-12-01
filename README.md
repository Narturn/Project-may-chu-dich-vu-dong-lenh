# Máy Chủ Dịch Vụ Dòng Lệnh (Command-Line Service Server)
## Đề Tài 31 — Học Phần Lập Trình Java Nâng Cao (AJP201)

Hệ thống máy chủ dịch vụ dòng lệnh đa luồng qua giao thức mạng TCP/IP bằng Java 21 thuần (Standard Library, không phụ thuộc framework bên thứ ba ngoài JUnit 5 cho kiểm thử). Hệ thống tuân thủ kiến trúc phân tầng, nguyên tắc phân tách trách nhiệm (Separation of Concerns), an toàn luồng và xử lý lỗi chuẩn mực.

---

## 1. Cấu Trúc Dự Án (Project Structure)

Dự án được tổ chức theo kiến trúc 3 tầng chuẩn mực kết hợp mô hình chia sẻ:

```
Project-may-chu-dich-vu-dong-lenh/
├── src/                               # Toàn bộ mã nguồn Java 21
│   ├── giaothuc/                      # Tầng Phân tích & Giao thức (Protocol & Shared Models)
│   │   ├── CommandException.java      # Custom unchecked exception (mang ErrorCode)
│   │   ├── ErrorCode.java             # Danh mục mã lỗi enum chuẩn
│   │   ├── ProtocolParser.java        # Phân tích cú pháp dòng lệnh thô thành Request
│   │   ├── Request.java               # Record bất biến biểu diễn bản tin yêu cầu
│   │   ├── Response.java              # Record bản tin phản hồi giao thức TCP (OK/ERR)
│   │   └── StatusCode.java            # Enum trạng thái phản hồi (OK, ERR)
│   ├── nghiepvu/                      # Tầng Nghiệp vụ & Điều phối (Core Domain & Dispatching)
│   │   ├── KetQua.java                # Sealed interface kết quả nội bộ (ThanhCong, ThatBai)
│   │   ├── CommandRegistry.java       # Đăng ký & tra cứu Map<String, Function<String, String>>
│   │   ├── CommandDispatcher.java     # Điều phối lệnh, bắt ngoại lệ & trả KetQua
│   │   ├── MetricsCollector.java      # Bộ đếm thống kê an toàn luồng (In-memory state)
│   │   ├── MetricsSnapshot.java       # Record sao chụp bất biến dữ liệu thống kê
│   │   ├── TimeHandler.java           # Xử lý lệnh TIME và DATE (F06)
│   │   ├── EchoHandler.java           # Xử lý lệnh ECHO (F07)
│   │   ├── UpperHandler.java          # Xử lý lệnh UPPER (F07)
│   │   ├── StatsHandler.java          # Xử lý lệnh STATS bằng Streams API (F09)
│   │   ├── CalcHandler.java           # Xử lý biểu thức CALC (F13 - Mở rộng)
│   │   ├── HelpHandler.java           # Trợ giúp lệnh HELP (F16 - Mở rộng)
│   │   ├── SessionHistoryManager.java # Quản lý lịch sử lệnh theo phiên (F14 - Mở rộng)
│   │   └── RateLimiter.java           # Giới hạn tần suất gọi lệnh (F15 - Mở rộng)
│   ├── luutru/                        # Tầng Dữ liệu & Lưu trữ (Data & Persistence)
│   │   └── MetricsRepository.java     # Đọc/ghi CSV qua MetricsSnapshot với try-with-resources
│   └── mang/                          # Tầng Mạng & Giao tiếp (Network & Presentation)
│       ├── CommandServer.java         # Máy chủ ServerSocket + ExecutorService + setSoTimeout
│       ├── ClientHandler.java         # Worker xử lý phiên kết nối của một client
│       └── ConsoleClient.java         # Ứng dụng khách dòng lệnh tương tác (Console UI)
├── docs/                              # Tài liệu phân tích và thiết kế
│   ├── danh-sach-chuc-nang.md         # Phân tích 16 chức năng (F01–F16)
│   └── so-do/                         # Kế hoạch thiết kế, rà soát và sơ đồ Draw.io
├── data/                              # Thư mục lưu trữ tệp số liệu bền vững (metrics.csv)
├── test/                              # Thư mục chứa các ca kiểm thử JUnit 5
└── reference/                         # Tài liệu học phần và kế hoạch triển khai
```

---

## 2. Các Quyết Định Kỹ Thuật Đã Thống Nhất

1. **Custom Exception:** `CommandException extends RuntimeException`, mang `ErrorCode` và thông điệp lỗi, tương thích 100% với `Function<String, String>` mà không vi phạm quy tắc biên dịch Lambda.
2. **Phân tách kết quả:** `CommandDispatcher` trả về `KetQua` (`KetQua.ThanhCong` / `KetQua.ThatBai`) nội bộ cho tầng nghiệp vụ. `ClientHandler` chịu trách nhiệm chuyển đổi sang `Response` (TCP protocol message).
3. **Phân tầng Metrics:** `MetricsCollector` thuộc package `nghiepvu` quản lý bộ đếm an toàn luồng trong RAM và tạo `MetricsSnapshot`; `MetricsRepository` thuộc package `luutru` đọc/ghi `metrics.csv` qua `MetricsSnapshot`.
4. **Mô hình đa luồng:** `ExecutorService` với Bể luồng cố định (mặc định 10 workers) kết hợp `Socket.setSoTimeout(60_000)` để giải phóng worker khi client nhàn rỗi, tránh nghẽn hàng đợi `LinkedBlockingQueue`.
5. **Mã lỗi Rate Limiter:** Thống nhất dùng `ErrorCode.ERR_RATE_LIMIT_EXCEEDED`.
6. **Phương thức Snapshot:** Thống nhất tên phương thức `MetricsCollector.getSnapshot()`.
7. **Bản tin Response:** Sử dụng `record Response(StatusCode status, String payload)`.

---

## 3. Yêu Cầu Môi Trường

- **Java Development Kit (JDK):** Java 21 LTS (Oracle JDK, Eclipse Temurin hoặc OpenJDK 21).
- Kiểm tra phiên bản môi trường:
  ```bash
  java -version
  javac -version
  ```
  *(Cả hai lệnh đều phải báo phiên bản `21.x.x`)*.

---

## 4. Biên Dịch & Chạy Chương Trình

### 4.1. Biên dịch toàn bộ mã nguồn

Mở terminal tại thư mục gốc của dự án (`Project-may-chu-dich-vu-dong-lenh`):

- **Trên Linux / macOS (Bash):**
  ```bash
  mkdir -p bin
  javac -d bin $(find src -name "*.java")
  ```

- **Trên Windows (PowerShell):**
  ```powershell
  if (!(Test-Path bin)) { New-Item -ItemType Directory -Path bin }
  javac -d bin (Get-ChildItem -Path src -Recurse -Filter *.java).FullName
  ```

- **Trên Windows (CMD):**
  ```cmd
  if not exist bin mkdir bin
  dir /s /b src\*.java > sources.txt
  javac -d bin @sources.txt
  del sources.txt
  ```

---

### 4.2. Khởi chạy Máy chủ (CommandServer)

Sau khi biên dịch thành công vào thư mục `bin`:

```bash
java -cp bin mang.CommandServer
```

Máy chủ sẽ lắng nghe mặc định trên cổng `8080` (hoặc cổng được chỉ định qua tham số dòng lệnh).

---

### 4.3. Khởi chạy Máy khách (ConsoleClient)

Mở một cửa sổ terminal mới và chạy:

```bash
java -cp bin mang.ConsoleClient
```

Mặc định máy khách sẽ kết nối tới `localhost:8080`.

---

### 4.4. Biên dịch và Chạy kiểm thử đơn vị (Unit Tests - JUnit 5)

Dự án sử dụng file standalone `junit-platform-console-standalone-1.14.4.jar` đặt tại thư mục `lib/`.

- **Biên dịch cả mã nguồn (`src/`) và kiểm thử (`test/`):**
  ```bash
  mkdir -p bin
  javac -cp "lib/junit-platform-console-standalone-1.14.4.jar:bin" -d bin $(find src test -name "*.java")
  ```

- **Thực thi toàn bộ kiểm thử đơn vị:**
  ```bash
  java -jar lib/junit-platform-console-standalone-1.14.4.jar execute --class-path bin --scan-class-path
  ```

### 4.5. Phạm vi hiện tại của F05

- `CommandServer` lắng nghe TCP, mặc định cổng `8080`, 10 worker và timeout đọc 60 giây. Cổng `0` cho phép hệ điều hành chọn cổng trống; `getPort()` trả cổng thực tế.
- Mỗi kết nối gửi được nhiều lệnh, đọc/ghi UTF-8, nhận đúng một dòng phản hồi cho mỗi lệnh. LF, CRLF và CR đều được hỗ trợ.
- Giới hạn tổng số phiên đang chạy và chờ bằng hai lần số worker (mặc định 20). Kết nối vượt giới hạn nhận `ERR ERR_INTERNAL` kèm thông báo máy chủ bận rồi đóng.
- Dòng quá 4096 ký tự bị từ chối ngay khi đọc, trả `ERR ERR_SYNTAX` và đóng phiên. Lỗi cú pháp/lệnh thông thường vẫn giữ kết nối cho lệnh tiếp theo.
- `stop()` và shutdown hook đóng cổng, đóng socket đang chạy/chờ rồi đợi worker kết thúc trong thời hạn hữu hạn. Một instance server chỉ khởi động một lần.
- F05 dùng Registry/Dispatcher thật của F04. Điểm chạy `main` hiện khởi tạo registry rỗng; các handler TIME/DATE, ECHO/UPPER và STATS sẽ được đăng ký khi hoàn thiện F06/F07/F09. Những Lambda trong test chỉ là dữ liệu kiểm thử hạ tầng mạng.
- Bộ đếm F08 đã tích hợp vào vòng đời kết nối; F12 nạp/lưu thống kê qua repository khi khởi động/dừng server. Lịch sử từng phiên được xử lý trong F14.
- Kiểm thử mạng nằm trong `test/mang/CommandServerTest.java`, gồm nhiều client đồng thời, lỗi lệnh, timeout, quá tải, mất kết nối, cổng bị chiếm và shutdown hook trong JVM riêng.

### 4.6. Máy khách tương tác F11

Khởi động server trước, sau đó mở terminal khác để chạy client:

```bash
java -cp bin mang.ConsoleClient
java -cp bin mang.ConsoleClient 127.0.0.1 8080
```

- Nếu bỏ tham số, client kết nối `localhost:8080`. Nhập `TIME`, `DATE`, `ECHO Xin chào`, `UPPER xin chào` hoặc `STATS` rồi nhấn Enter; phản hồi `OK ...` / `ERR ...` được hiển thị nguyên dòng.
- Client đọc/ghi UTF-8. Thời gian chờ kết nối là 5 giây; thời gian chờ phản hồi là 65 giây. Khi mất kết nối hoặc hết thời gian chờ, client báo lỗi và đóng phiên.
- Gõ `QUIT` hoặc `EXIT` (không phân biệt hoa/thường) để thoát ngay tại client; chưa gửi lệnh điều khiển phiên F16 lên server. EOF cũng kết thúc phiên; shutdown hook đóng kết nối khi JVM thoát, gồm Ctrl+C thông thường.
- Mỗi yêu cầu chỉ có một dòng, tối đa 4096 ký tự. Lỗi nhập quá dài được báo tại client và vẫn cho nhập tiếp; lỗi lệnh do server trả về cũng không làm kết thúc phiên.
- `ConsoleClient` hỗ trợ `try-with-resources` khi dùng từ mã Java. Socket được đóng khi kết thúc vòng nhập; các luồng console của bên gọi được giữ mở.
- Kiểm thử F11 nằm tại `test/mang/ConsoleClientTest.java`, gồm giao tiếp với server thật, EOF, thoát cục bộ, mất kết nối, timeout và chạy client trong JVM riêng.

### 4.7. Lưu và khôi phục thống kê F12

- Server mặc định dùng `data/metrics.csv` tính từ thư mục đang chạy. Lần đầu chưa có tệp thì bắt đầu với bộ đếm rỗng; khi dừng bình thường sẽ tạo thư mục và tệp dữ liệu.
- CSV dùng UTF-8, gồm bốn cột như ví dụ sau. Tên lệnh được chuẩn hóa chữ hoa; dấu phẩy và nháy kép trong tên được escape theo CSV.

```csv
MetricType,Key,Value,LastUpdated
CONNECTION,TOTAL,4,2026-11-21T10:00
COMMAND,ECHO,2,2026-11-21T10:00
COMMAND,TIME,1,2026-11-21T10:00
```

- Khởi động lại sẽ nạp tổng kết nối và lượt gọi từng lệnh. `activeConnections` luôn bắt đầu từ 0 vì kết nối của lần chạy trước đã mất. Thời điểm snapshot lấy từ `LastUpdated` mới nhất trong tệp.
- Tệp rỗng, sai tiêu đề, sai số cột, bộ đếm âm/tràn số, thời gian sai hoặc lệnh trùng đều gây lỗi có thông tin dòng. Server không khởi động khi nạp thất bại và không ghi đè tệp hỏng bằng dữ liệu rỗng.
- Khi dừng, server đóng các kết nối và đợi worker kết thúc trước khi tạo snapshot. Nếu worker chưa dừng hoặc luồng dừng bị ngắt, không lưu snapshot chưa ổn định.
- Dữ liệu được ghi vào tệp tạm cùng thư mục; đóng writer rồi mới thay thế tệp cũ, ưu tiên thao tác atomic nếu hệ thống tệp hỗ trợ. Lỗi đọc/ghi được báo kèm nguyên nhân gốc.
- F12 hiện lưu khi dừng bình thường, gồm shutdown hook. Tắt cưỡng bức không chạy hook có thể mất số liệu của phiên hiện tại; chưa có lưu định kỳ. Tệp thống kê và tệp tạm mặc định không đưa vào Git.
- Kiểm thử nằm ở `test/luutru/MetricsRepositoryTest.java` và `test/mang/MetricsPersistenceTest.java`, gồm khôi phục qua các lần chạy và main/shutdown hook thật trong JVM riêng.

### 4.8. Lịch sử lệnh F14

Gõ `HISTORY` trong `ConsoleClient` để xem tối đa 20 lệnh chạy thành công gần nhất của kết nối hiện tại. Kết nối mới trả `OK []`. Lịch sử chỉ tồn tại trong bộ nhớ của phiên.

Mỗi mục gồm thời điểm máy chủ nhận lệnh, tên lệnh và tham số. Các mục xếp từ cũ đến mới. Ký tự `\n` phân cách các mục trên cùng một dòng phản hồi.

```text
> ECHO Xin chào
OK Xin chào
> HISTORY
OK [2026-12-02 10:30:00 ECHO Xin chào]
```

`HISTORY` không nhận tham số. Lượt xem thành công được đếm trong `STATS`. Danh sách lịch sử bỏ qua `HISTORY` và các lệnh lỗi.

### 4.9. Giới hạn tần suất F15

Mỗi kết nối TCP được nhận tối đa 30 yêu cầu trong bất kỳ khoảng 10 giây nào. Server kiểm tra từng dòng trước khi phân tích cú pháp. Mỗi lượt được cho qua hết hạn sau 10 giây kể từ lúc server nhận lượt đó.

Khi hết lượt, server trả `ERR ERR_RATE_LIMIT_EXCEEDED Vượt quá giới hạn tần suất yêu cầu` và giữ kết nối để client thử lại. Chỉ những lượt được cho qua mới chiếm chỗ trong cửa sổ. Từng kết nối có cửa sổ riêng và dữ liệu được dọn khi phiên kết thúc.
