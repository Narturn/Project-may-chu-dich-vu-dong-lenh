# Máy Chủ Dịch Vụ Dòng Lệnh (Command-Line Service Server)

> **Học phần:** Lập trình Java nâng cao (`AJP201`) — **Đề tài 31**  
> **Công nghệ:** Java 21 LTS thuần (Standard Library), TCP Socket, Multithreading (`ExecutorService`), Collections, Java Streams API, JUnit 5.

## Mục lục

1. [Tổng quan dự án](#1-tổng-quan-dự-án)
2. [Tính năng hệ thống](#2-tính-năng-hệ-thống)
3. [Yêu cầu môi trường](#3-yêu-cầu-môi-trường)
4. [Hướng dẫn chạy nhanh](#4-hướng-dẫn-chạy-nhanh)
5. [Danh mục lệnh chi tiết](#5-danh-mục-lệnh-chi-tiết)
6. [Xử lý lỗi và giới hạn hệ thống](#6-xử-lý-lỗi-và-giới-hạn-hệ-thống)
7. [Lưu trữ và khôi phục dữ liệu](#7-lưu-trữ-và-khôi-phục-dữ-liệu)
8. [Chạy kiểm thử tự động](#8-chạy-kiểm-thử-tự-động)
9. [Cấu trúc dự án](#9-cấu-trúc-dự-án)
10. [Thành viên thực hiện](#10-thành-viên-thực-hiện)
11. [Thông tin học phần](#11-thông-tin-học-phần)

---

## 1. Tổng quan dự án

**Command-Line Service Server** là hệ thống mạng theo mô hình **Client–Server** sử dụng **Java TCP Socket**, cho phép nhiều máy khách dòng lệnh kết nối đồng thời, gửi lệnh văn bản UTF-8 một dòng và nhận phản hồi chuẩn hóa (`OK <kết_quả>` hoặc `ERR <mã_lỗi> <thông_báo>`).

Hệ thống được xây dựng hoàn toàn bằng **Java 21 Standard Library** (không phụ thuộc framework ngoài, chỉ dùng JUnit 5 cho kiểm thử), tuân thủ kiến trúc phân tầng rõ ràng: tầng nghiệp vụ (`nghiepvu`) độc lập hoàn toàn với tầng mạng (`mang`) và tầng lưu trữ (`luutru`).

```mermaid
flowchart LR
    C1["ConsoleClient A"] -->|TCP UTF-8| S["CommandServer (ExecutorService)"]
    C2["ConsoleClient B"] -->|TCP UTF-8| S
    C3["ConsoleClient C"] -->|TCP UTF-8| S

    S --> H["ClientHandler (Worker)"]
    H --> RL["RateLimiter (F15)"]
    H --> P["ProtocolParser (F03)"]
    H --> D["CommandDispatcher (F04)"]
    H --> SH["SessionHistoryManager (F14)"]

    D --> R["CommandRegistry (Map)"]
    D --> M["MetricsCollector (F08)"]
    R --> CMD["Handlers: TIME, DATE, ECHO, UPPER, STATS, CALC, HELP"]
    M <-->|MetricsSnapshot| REPO["MetricsRepository (F12) - data/metrics.csv"]
```

---

## 2. Tính năng hệ thống

Toàn bộ **16 chức năng (F01–F16)** trong đặc tả đề tài đã được hoàn thiện và kiểm thử:

### 2.1. Danh sách chức năng theo nhóm

| Nhóm | Mã | Chức năng | Thành phần chính |
|---|---|---|---|
| **Phần lõi (Core)** | **F01** | Mô hình bản tin giao thức bất biến `Request` / `Response` | `Request`, `Response`, `StatusCode` |
| | **F02** | Hệ thống mã lỗi chuẩn và ngoại lệ `CommandException` | `ErrorCode`, `CommandException` |
| | **F03** | Phân tích cú pháp dòng lệnh văn bản UTF-8 | `ProtocolParser` |
| | **F04** | Khung đăng ký `Map<String, Function<String, String>>` và điều phối lệnh | `CommandRegistry`, `CommandDispatcher`, `KetQua` |
| | **F05** | Máy chủ TCP đa luồng (`ExecutorService` Fixed Thread Pool + `setSoTimeout`) | `CommandServer`, `ClientHandler` |
| **Chức năng chính** | **F06** | Lệnh thời gian hệ thống `TIME` và `DATE` (`java.time`) | `TimeHandler` |
| | **F07** | Lệnh xử lý chuỗi `ECHO` và `UPPER` (hỗ trợ Unicode UTF-8) | `EchoHandler`, `UpperHandler` |
| | **F08** | Bộ đếm thống kê an toàn luồng (kết nối & tần suất lệnh) | `MetricsCollector`, `MetricsSnapshot` |
| | **F09** | Lệnh `STATS` tổng hợp và sắp xếp thống kê bằng Java Streams API | `StatsHandler` |
| | **F10** | Chuẩn hóa phản hồi trạng thái `OK` / `ERR` một dòng an toàn | `Response` |
| | **F11** | Ứng dụng máy khách dòng lệnh tương tác (`ConsoleClient`) | `ConsoleClient` |
| | **F12** | Lưu trữ và khôi phục số liệu thống kê ra tệp CSV | `MetricsRepository` |
| **Mở rộng (Extended)** | **F13** | Lệnh `CALC` đánh giá biểu thức toán học (Shunting-yard / Postfix) | `CalcHandler` |
| | **F14** | Lệnh `HISTORY` xem lịch sử lệnh theo từng phiên kết nối | `SessionHistoryManager` |
| | **F15** | Bộ lọc giới hạn tốc độ trượt cửa sổ thời gian (Rate Limiter) | `RateLimiter` |
| | **F16** | Lệnh trợ giúp `HELP` động và điều khiển phiên `QUIT` / `EXIT` | `HelpHandler`, `ClientHandler` |

### 2.2. Tóm tắt nhanh các lệnh hỗ trợ

| Lệnh | Mô tả | Ví dụ |
|---|---|---|
| `HELP` | Liệt kê tất cả lệnh đang hỗ trợ | `HELP` |
| `TIME` | Xem giờ hiện tại (`HH:mm:ss`) | `TIME` |
| `DATE` | Xem ngày hiện tại (`yyyy-MM-dd`) | `DATE` |
| `ECHO` | Phản hồi nguyên văn chuỗi tham số | `ECHO Xin chào Java` |
| `UPPER` | Chuyển chuỗi tham số sang chữ in hoa | `UPPER xin chào` |
| `STATS` | Xem thống kê kết nối và lượt dùng lệnh | `STATS` |
| `CALC` | Tính giá trị biểu thức toán học | `CALC (2 + 3) * 4` |
| `HISTORY` | Xem tối đa 20 lệnh thành công gần nhất trong phiên | `HISTORY` |
| `QUIT` / `EXIT` | Thoát phiên kết nối an toàn | `QUIT` |

Ngoài ra, máy chủ tự động kích hoạt **Rate Limiter (F15)** giới hạn tối đa **30 yêu cầu / 10 giây** trên mỗi kết nối TCP.

---

## 3. Yêu cầu môi trường

- **Java Development Kit (JDK):** Phiên bản **Java 21 LTS** trở lên (OpenJDK 21, Eclipse Temurin 21 hoặc Oracle JDK 21).
- **Không yêu cầu IDE** hay công cụ build (Maven/Gradle) — biên dịch và chạy trực tiếp từ dòng lệnh.
- **Kiểm thử đơn vị:** File `lib/junit-platform-console-standalone-1.14.4.jar` đã được tích hợp sẵn trong repository.

Kiểm tra phiên bản Java trên máy:

```bash
java -version
javac -version
```

Cả hai lệnh cần hiển thị phiên bản `21.x.x` (hoặc mới hơn).

---

## 4. Hướng dẫn chạy nhanh

### Bước 1: Clone repository

```bash
git clone https://github.com/Narturn/Project-may-chu-dich-vu-dong-lenh.git
cd Project-may-chu-dich-vu-dong-lenh
```

### Bước 2: Biên dịch mã nguồn

- **Linux / macOS (Bash hoặc Fish ≥ 3.4):**

```bash
mkdir -p bin
javac -d bin $(find src -name "*.java")
```

- **Fish shell (mọi phiên bản):**

```fish
mkdir -p bin
javac -d bin (find src -name "*.java")
```

- **Windows (PowerShell):**

```powershell
if (!(Test-Path bin)) { New-Item -ItemType Directory -Path bin }
javac -d bin (Get-ChildItem -Path src -Recurse -Filter *.java).FullName
```

- **Windows (CMD):**

```cmd
if not exist bin mkdir bin
dir /s /b src\*.java > sources.txt
javac -d bin @sources.txt
del sources.txt
```

### Bước 3: Khởi động Server (Terminal 1)

```bash
java -cp bin mang.CommandServer
```

- Mặc định server lắng nghe trên cổng **`8080`**.
- Để chạy trên cổng khác (ví dụ `9090`):

```bash
java -cp bin mang.CommandServer 9090
```

- **Dấu hiệu sẵn sàng:** Terminal hiển thị `Máy chủ đang lắng nghe cổng 8080`.
- **Lưu ý:** Giữ nguyên Terminal này chạy trong suốt quá trình sử dụng. Khi muốn dừng server và lưu thống kê ra `data/metrics.csv`, nhấn **`Ctrl + C`**.

### Bước 4: Khởi động Client (Terminal 2)

Mở một cửa sổ Terminal mới tại cùng thư mục dự án:

```bash
java -cp bin mang.ConsoleClient
```

- Mặc định client kết nối tới **`localhost:8080`**.
- Nếu kết nối tới địa chỉ hoặc cổng khác:

```bash
java -cp bin mang.ConsoleClient 127.0.0.1 9090
```

- Khi kết nối thành công, màn hình hiển thị dấu nhắc `>` để bạn nhập lệnh:

```text
Đã kết nối tới localhost:8080
Nhập lệnh, QUIT/EXIT để thoát.
> HELP
OK Commands: CALC <expr>, DATE, ECHO <text>, EXIT, HELP, HISTORY, QUIT, STATS, TIME, UPPER <text>
> ECHO Xin chào AJP201
OK Xin chào AJP201
> CALC (2 + 3) * 4 - 10 / 2
OK 15
> QUIT
Đã ngắt kết nối.
```

### Bước 5: Kết nối đồng thời nhiều Client

Bạn có thể mở thêm **Terminal 3**, **Terminal 4**, ... và chạy lại `java -cp bin mang.ConsoleClient` để nhiều người dùng kết nối song song tới cùng một Server:

```text
Terminal 2 (Client A) ──┐
Terminal 3 (Client B) ──┼──▶ TCP :8080 ──▶ CommandServer (Fixed Thread Pool: 10 workers)
Terminal 4 (Client C) ──┘
```

- Mỗi Client có một phiên độc lập, lịch sử `HISTORY` riêng và hạn mức `RateLimiter` riêng.
- Server phục vụ đồng thời qua bể luồng cố định mặc định **10 workers** (tối đa **20 kết nối** bao gồm đang phục vụ và đang chờ trong hàng đợi).
- Khi một Client thoát (`QUIT`/`EXIT` hoặc đóng cửa sổ), các Client khác vẫn hoạt động bình thường. Bạn có thể gõ `STATS` ở một Client đang mở để xem `TotalConnections` và `ActiveConnections` cập nhật theo thời gian thực.

### Bước 6: Đóng gói và chạy bằng tệp JAR

Để đóng gói ứng dụng thành tệp `.jar` thực thi độc lập (chỉ gồm mã nguồn chính trong `src/`, không kèm file test):

- **Linux / macOS:**

```bash
rm -rf bin && mkdir -p bin
javac -encoding UTF-8 -d bin $(find src -name "*.java")
jar cfe command-server.jar mang.CommandServer -C bin .
```

- **Windows (PowerShell):**

```powershell
if (Test-Path bin) { Remove-Item -Recurse -Force bin }
New-Item -ItemType Directory -Path bin | Out-Null
javac -encoding UTF-8 -d bin (Get-ChildItem -Path src -Recurse -Filter *.java).FullName
jar cfe command-server.jar mang.CommandServer -C bin .
```

Chạy Server và Client trực tiếp từ `command-server.jar`:

```bash
# Terminal 1 — Khởi động Server (mặc định cổng 8080, hoặc truyền cổng: java -jar command-server.jar 9090)
java -jar command-server.jar

# Terminal 2 — Kết nối Client (mặc định localhost:8080, hoặc truyền host port)
java -cp command-server.jar mang.ConsoleClient
```

---

## 5. Danh mục lệnh chi tiết

> Mọi tên lệnh **không phân biệt chữ hoa/thường** (`time`, `Time`, `TIME` đều hợp lệ). Phản hồi thành công luôn có tiền tố `OK`, phản hồi lỗi luôn có tiền tố `ERR <MÃ_LỖI> <THÔNG_BÁO>`.

### 5.1. Nhóm lệnh tiện ích cơ bản (Utility Commands)

| Lệnh | Cú pháp | Mục đích | Ví dụ nhập | Kết quả minh họa |
|---|---|---|---|---|
| `TIME` | `TIME` | Trả về giờ hệ thống hiện tại (`HH:mm:ss`). Bỏ qua tham số thừa. | `TIME` | `OK 20:30:15` |
| `DATE` | `DATE` | Trả về ngày hệ thống hiện tại (`yyyy-MM-dd`). Bỏ qua tham số thừa. | `DATE` | `OK 2026-12-05` |
| `ECHO` | `ECHO [text]` | Phản hồi nguyên văn chuỗi tham số (hỗ trợ tiếng Việt UTF-8). Không có tham số trả `OK`. | `ECHO Xin chào Java 21` | `OK Xin chào Java 21` |
| `UPPER` | `UPPER <text>` | Chuyển toàn bộ chuỗi tham số sang chữ in hoa (`Locale.ROOT`). Bắt buộc có tham số. | `UPPER xin chào việt nam` | `OK XIN CHÀO VIỆT NAM` |

### 5.2. Nhóm lệnh tính toán (Mathematical Commands)

| Lệnh | Cú pháp | Mục đích | Ví dụ nhập | Kết quả minh họa |
|---|---|---|---|---|
| `CALC` | `CALC <expr>` | Đánh giá biểu thức số học gồm `+`, `-`, `*`, `/`, ngoặc `()`, dấu một ngôi `+`/`-` (đầu biểu thức hoặc sau `(`), số thập phân và ký pháp khoa học (`e`/`E`). | `CALC (2 + 3) * 4` | `OK 20` |

**Các ví dụ chi tiết cho `CALC`:**

```text
> CALC 1 + 2                  -> OK 3
> CALC 2 + 3 * 4              -> OK 14          (ưu tiên * / trước + -)
> CALC 10 - 3 - 2             -> OK 5           (kết hợp trái sang phải)
> CALC ((1 + 2) * (3 + 4))/7  -> OK 3           (ngoặc lồng nhau nhiều tầng)
> CALC -5 + 3                 -> OK -2          (dấu âm một ngôi đầu biểu thức)
> CALC 3 + (-5) * 2           -> OK -7          (số âm trong ngoặc)
> CALC 5 / 2                  -> OK 2.5         (số thập phân)
> CALC 1.5e+2 + 50            -> OK 200         (ký pháp khoa học)
```

> **Lưu ý:** Không chấp nhận hai toán tử đứng liền nhau ngoài ngoặc (ví dụ `1 + -2` hoặc `10 * -2` sẽ trả `ERR_SYNTAX`); hãy bọc số âm trong ngoặc như `10 * (-2)`.

### 5.3. Nhóm lệnh thông tin & thống kê (Information Commands)

| Lệnh | Cú pháp | Mục đích | Ví dụ nhập | Kết quả minh họa |
|---|---|---|---|---|
| `HELP` | `HELP` | Liệt kê động toàn bộ lệnh đã đăng ký cùng `HISTORY`, `QUIT`, `EXIT` theo thứ tự bảng chữ cái. Bỏ qua tham số thừa. | `HELP` | `OK Commands: CALC <expr>, DATE, ECHO <text>, EXIT, HELP, HISTORY, QUIT, STATS, TIME, UPPER <text>` |
| `STATS` | `STATS` | Tổng hợp tổng kết nối, kết nối đang hoạt động và số lượt thực thi từng lệnh bằng Streams API (giảm dần theo số lượt, bằng lượt thì tăng dần theo tên). Bỏ qua tham số thừa. | `STATS` | `OK TotalConnections=3 \| ActiveConnections=1 \| Commands=[ECHO=4, CALC=2, TIME=1]` |

*(Khi chưa có lệnh nào thực thi thành công, phần danh sách lệnh hiển thị `Commands=[NONE]`. Lượt gọi `STATS` hiện tại được cộng vào bộ đếm sau khi trả kết quả, nên sẽ xuất hiện ở lần gọi `STATS` kế tiếp).*

### 5.4. Nhóm lệnh điều khiển phiên (Session Commands)

| Lệnh | Cú pháp | Mục đích | Ví dụ nhập | Kết quả minh họa |
|---|---|---|---|---|
| `HISTORY` | `HISTORY` | Hiển thị tối đa **20 lệnh thực thi thành công gần nhất** của kết nối hiện tại (từ cũ đến mới, phân cách bằng `\n` trên 1 dòng). Không nhận tham số; không lưu chính lệnh `HISTORY` và các lệnh lỗi. | `HISTORY` | `OK [2026-12-05 20:30:10 ECHO Xin chào\n2026-12-05 20:30:12 CALC 2+3]` (phiên mới trả `OK []`) |
| `QUIT` / `EXIT` | `QUIT` hoặc `EXIT` | Kết thúc phiên làm việc an toàn. | `QUIT` | Xem ghi chú bên dưới |

> **Lưu ý hành vi `QUIT` / `EXIT` giữa `ConsoleClient` và Server:**
> - Khi gõ `QUIT` hoặc `EXIT` trong vòng lặp tương tác của `ConsoleClient`, ứng dụng client thoát cục bộ ngay, in `Đã ngắt kết nối.` và đóng kết nối TCP.
> - Khi một TCP client (như `nc`, `telnet`, hoặc gọi `ConsoleClient.sendRequest("QUIT")`) gửi trực tiếp `QUIT` / `EXIT` tới Server:
>   - Không có tham số → Server phản hồi `OK BYE`, gọi `flush()` rồi đóng phiên kết nối.
>   - Có tham số thừa (ví dụ `QUIT now`) → Server phản hồi `ERR ERR_INVALID_ARGUMENT Lệnh QUIT không nhận tham số` và giữ nguyên kết nối.

---

## 6. Xử lý lỗi và giới hạn hệ thống

### 6.1. Bảng mã lỗi chuẩn

| Tình huống | Mã lỗi | Ý nghĩa |
|---|---|---|
| Lệnh không tồn tại | `ERR_UNKNOWN_COMMAND` | Tên lệnh chưa được đăng ký trong hệ thống |
| Sai cú pháp | `ERR_SYNTAX` | Dòng rỗng, vượt quá 4096 ký tự, chứa ký tự xuống dòng lồng, hoặc sai cú pháp biểu thức `CALC` |
| Tham số không hợp lệ | `ERR_INVALID_ARGUMENT` | Thiếu tham số bắt buộc (`UPPER`, `CALC`), chia cho 0, tràn số, hoặc truyền tham số thừa cho `HISTORY`/`QUIT`/`EXIT` |
| Lỗi nội bộ | `ERR_INTERNAL` | Ngoại lệ không mong muốn trong handler hoặc server đã đạt giới hạn kết nối tối đa |
| Vượt giới hạn tốc độ | `ERR_RATE_LIMIT_EXCEEDED` | Gửi quá **30 yêu cầu trong 10 giây** trên một kết nối |

### 6.2. Ví dụ phản hồi lỗi thực tế

```text
>
ERR ERR_SYNTAX Dòng lệnh không được rỗng
> ABC
ERR ERR_UNKNOWN_COMMAND Lệnh 'ABC' không tồn tại trong hệ thống
> UPPER
ERR ERR_INVALID_ARGUMENT Tham số của lệnh UPPER không được để trống
> CALC 10 / 0
ERR ERR_INVALID_ARGUMENT Không thể chia cho 0
> CALC (1 + 2
ERR ERR_SYNTAX Thiếu dấu ngoặc đóng ')'
> HISTORY extra
ERR ERR_INVALID_ARGUMENT HISTORY không nhận tham số
```

> **Tính bền vững của kết nối:** Khi Client gửi dòng rỗng, lệnh không tồn tại, sai cú pháp thông thường, lỗi tham số/chia cho 0 hay vượt giới hạn tốc độ, Server trả về phản hồi `ERR ...` và **giữ nguyên kết nối** để bạn tiếp tục nhập lệnh kế tiếp. Ngoại lệ duy nhất là dòng vượt quá 4096 ký tự: Server trả `ERR ERR_SYNTAX` và chủ động đóng phiên đó.

### 6.3. Các giới hạn vận hành

- **Độ dài dòng lệnh:** Tối đa **4096 ký tự** mỗi dòng (`ProtocolParser.MAX_LINE_LENGTH`). Client báo lỗi cục bộ và cho nhập lại; phía Server nếu nhận dòng vượt ngưỡng sẽ trả `ERR ERR_SYNTAX` và đóng phiên đó để bảo vệ bộ nhớ.
- **Giới hạn tần suất (Rate Limiter):** Tối đa **30 yêu cầu / 10 giây** cho mỗi kết nối TCP (cửa sổ trượt theo từng kết nối; các yêu cầu bị từ chối không chiếm chỗ trong cửa sổ).
- **Thời gian chờ nhàn rỗi (`setSoTimeout`):** Server tự động đóng kết nối nếu Client không gửi lệnh nào trong **60 giây** để giải phóng worker trong Thread Pool.
- **Giới hạn kết nối đồng thời:** Bể luồng cố định **10 workers**, tối đa **20 kết nối** (10 đang chạy + 10 chờ). Kết nối thứ 21 trở đi nhận `ERR ERR_INTERNAL Máy chủ đang bận, vui lòng kết nối lại` rồi đóng.

---

## 7. Lưu trữ và khôi phục dữ liệu

Hệ thống phân tách rõ hai loại dữ liệu:

### 7.1. Thống kê toàn Server — Lưu bền vững ra CSV (F12)

- **Vị trí tệp mặc định:** `data/metrics.csv` (tính từ thư mục làm việc khi khởi chạy `CommandServer`).
- **Dữ liệu được lưu:** Tổng số kết nối (`CONNECTION,TOTAL`) và số lượt thực thi thành công của từng loại lệnh (`COMMAND,<TÊN_LỆNH>`), định dạng UTF-8:

```csv
MetricType,Key,Value,LastUpdated
CONNECTION,TOTAL,4,2026-12-05T20:15:00
COMMAND,CALC,2,2026-12-05T20:15:00
COMMAND,ECHO,5,2026-12-05T20:15:00
```

- **Thời điểm ghi dữ liệu:** `CommandServer` đăng ký JVM Shutdown Hook gọi `CommandServer.stop()`. Khi bạn dừng server bình thường bằng **`Ctrl + C`** (`SIGINT`/`SIGTERM`), server sẽ:
  1. Đóng `ServerSocket` và các socket client đang mở/chờ.
  2. Gọi `threadPool.shutdown()` và đợi tối đa 3 giây (`awaitTermination`); nếu worker chưa dừng hết, gọi `shutdownNow()` và đợi thêm 3 giây.
  3. Chỉ khi mọi worker đã kết thúc và dữ liệu ban đầu đã được nạp thành công, server mới chụp `MetricsSnapshot`, ghi ra tệp tạm cùng thư mục rồi thay thế nguyên tử (`ATOMIC_MOVE`, fallback `REPLACE_EXISTING`) vào `data/metrics.csv`. Nếu worker không dừng kịp, server không lưu để tránh ghi số liệu chưa ổn định.
- **Khi khởi động lại Server:** Tự động nạp lại `totalConnections` và `commandCounts`; riêng `activeConnections` luôn đặt về **`0`** vì các socket phiên cũ không còn tồn tại.
- **Xử lý trường hợp biên:**
  - *Lần chạy đầu (chưa có tệp):* Server khởi động với bộ đếm bằng `0`, tự tạo thư mục `data/` và `data/metrics.csv` khi dừng bình thường.
  - *Tệp bị hỏng / sai định dạng / không đọc được:* Server báo lỗi chi tiết kèm số dòng và **từ chối khởi động** để không ghi đè tệp hỏng bằng dữ liệu rỗng.
  - *Tắt cưỡng bức (`kill -9`):* JVM không chạy shutdown hook nên số liệu của phiên chưa dừng bình thường sẽ không kịp lưu.

### 7.2. Lịch sử lệnh từng phiên (`HISTORY` — F14)

- Chỉ lưu **trong bộ nhớ RAM** gắn riêng với từng kết nối `ClientHandler` (tối đa **20 lệnh thành công gần nhất**).
- **Không lưu ra tệp CSV** và tự động được giải phóng khi kết nối đóng để tránh rò rỉ bộ nhớ.

---

## 8. Chạy kiểm thử tự động

Dự án sử dụng **JUnit 5** qua file `lib/junit-platform-console-standalone-1.14.4.jar`.

### Bước 1: Biên dịch toàn bộ `src/` và `test/`

- **Bash (hoặc Fish ≥ 3.4):**

```bash
mkdir -p bin
javac -cp "lib/junit-platform-console-standalone-1.14.4.jar:bin" -d bin $(find src test -name "*.java")
```

- **Fish shell (mọi phiên bản):**

```fish
mkdir -p bin
javac -cp "lib/junit-platform-console-standalone-1.14.4.jar:bin" -d bin (find src test -name "*.java")
```

### Bước 2: Chạy toàn bộ test suite

```bash
java -jar lib/junit-platform-console-standalone-1.14.4.jar execute --class-path bin --scan-class-path
```

- **Lệnh 1** biên dịch mã nguồn chính cùng toàn bộ unit test và integration test vào `bin/`.
- **Lệnh 2** tự động quét và thực thi toàn bộ test suite bằng JUnit Platform Console.
- **Cách đọc kết quả:** Kiểm tra bảng tổng kết ở cuối output:
  - **PASS toàn bộ:** Khi số `tests successful` bằng `tests started`, đồng thời `0 tests failed` và `0 tests aborted` (từng test được đánh dấu `✔`).
  - **FAIL:** JUnit đánh dấu `✘` ở các test thất bại và in chi tiết nguyên nhân + stack trace tại mục `Failures`.

---

## 9. Cấu trúc dự án

```text
Project-may-chu-dich-vu-dong-lenh/
├── src/                               # Toàn bộ mã nguồn Java 21
│   ├── giaothuc/                      # Tầng Phân tích & Giao thức (F01, F02, F03, F10)
│   │   ├── CommandException.java      # Custom unchecked exception mang ErrorCode
│   │   ├── ErrorCode.java             # Enum danh mục 5 mã lỗi chuẩn
│   │   ├── ProtocolParser.java        # Phân tích cú pháp dòng lệnh thành Request
│   │   ├── Request.java               # Record bất biến biểu diễn yêu cầu
│   │   ├── Response.java              # Record bản tin phản hồi TCP 1 dòng (OK/ERR)
│   │   └── StatusCode.java            # Enum mã trạng thái (OK, ERR)
│   ├── nghiepvu/                      # Tầng Nghiệp vụ & Điều phối (độc lập Socket & I/O)
│   │   ├── KetQua.java                # Sealed interface kết quả nội bộ (ThanhCong, ThatBai)
│   │   ├── CommandRegistry.java       # Đăng ký & tra cứu Map<String, Function<String, String>>
│   │   ├── CommandDispatcher.java     # Điều phối lệnh, ghi nhận thống kê & bắt ngoại lệ
│   │   ├── MetricsCollector.java      # Bộ đếm thống kê in-memory an toàn luồng (F08)
│   │   ├── MetricsSnapshot.java       # Record bản sao chụp bất biến số liệu thống kê
│   │   ├── TimeHandler.java           # Xử lý lệnh TIME và DATE (F06)
│   │   ├── EchoHandler.java           # Xử lý lệnh ECHO (F07)
│   │   ├── UpperHandler.java          # Xử lý lệnh UPPER (F07)
│   │   ├── StatsHandler.java          # Xử lý lệnh STATS bằng Streams API (F09)
│   │   ├── CalcHandler.java           # Đánh giá biểu thức CALC (F13)
│   │   ├── SessionHistoryManager.java # Lưu lịch sử phiên HISTORY (F14)
│   │   ├── RateLimiter.java           # Giới hạn tốc độ cửa sổ trượt (F15)
│   │   └── HelpHandler.java           # Trợ giúp lệnh HELP động (F16)
│   ├── luutru/                        # Tầng Dữ liệu & Lưu trữ (F12)
│   │   └── MetricsRepository.java     # Đọc/ghi data/metrics.csv qua MetricsSnapshot
│   └── mang/                          # Tầng Mạng & Giao tiếp (F05, F11, F16)
│       ├── CommandServer.java         # Máy chủ ServerSocket + ExecutorService + Shutdown Hook
│       ├── ClientHandler.java         # Worker xử lý phiên, RateLimiter, QUIT/EXIT, KetQua -> Response
│       └── ConsoleClient.java         # Ứng dụng máy khách dòng lệnh tương tác
├── test/                              # Kiểm thử đơn vị & tích hợp JUnit 5 (theo từng package)
├── docs/                              # Đặc tả chức năng (F01–F16) và sơ đồ thiết kế Draw.io
├── lib/                               # JUnit 5 standalone console JAR
├── data/                              # Thư mục lưu trữ tệp thống kê bền vững (metrics.csv)
├── bin/                               # Thư mục chứa bytecode .class sau khi biên dịch
├── GEMINI.md                          # Quy ước làm việc và tiêu chuẩn kỹ thuật của dự án
└── README.md                          # Tài liệu giới thiệu và hướng dẫn sử dụng
```

### Các quyết định kiến trúc cốt lõi

1. **`CommandException extends RuntimeException`:** Mang theo `ErrorCode` và thông điệp lỗi, tương thích 100% với `Function<String, String>` khi viết Lambda/Method Reference mà không vi phạm kiểm tra checked exception.
2. **Tách biệt `KetQua` và `Response`:** `CommandDispatcher` trả `sealed interface KetQua` (`ThanhCong` / `ThatBai`) nội bộ cho tầng `nghiepvu`; `ClientHandler` tại tầng `mang` chuyển đổi `KetQua` sang `record Response` trước khi gửi qua Socket.
3. **Tách biệt `MetricsCollector` và `MetricsRepository`:** `MetricsCollector` (`nghiepvu`) quản lý bộ đếm RAM an toàn luồng và tạo `MetricsSnapshot`; `MetricsRepository` (`luutru`) chỉ đọc/ghi CSV qua `MetricsSnapshot`.
4. **`ExecutorService` + `setSoTimeout`:** Dùng Fixed Thread Pool cố định kết hợp timeout đọc 60 giây để tránh cạn kiệt luồng và tránh treo kết nối nhàn rỗi.

---

## 10. Thành viên thực hiện

Phân công triển khai 16 chức năng theo [docs/danh-sach-chuc-nang.md](docs/danh-sach-chuc-nang.md):

| Thành viên | Chức năng phụ trách |
|---|---|
| **Trần Hoàng Giáo** | F01, F04, F06, F07, F08, F09, F10, F13, F16 |
| **Nguyễn Duy Hải** | F02, F03, F05, F11, F12, F14, F15 |

---

## 11. Thông tin học phần

- **Môn học:** Lập trình Java nâng cao (`AJP201`)
- **Đề tài:** Đề tài 31 — Máy chủ dịch vụ dòng lệnh (Command-Line Service Server)
- **Repository:** https://github.com/Narturn/Project-may-chu-dich-vu-dong-lenh
- **Tài liệu thiết kế chi tiết:** Xem thêm trong thư mục [docs/danh-sach-chuc-nang.md](docs/danh-sach-chuc-nang.md) và `docs/so-do/`.
