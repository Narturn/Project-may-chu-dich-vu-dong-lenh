package mang;

import giaothuc.ProtocolParser;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Client console F11: một lần gửi một dòng lệnh và nhận một dòng phản hồi qua TCP. */
public class ConsoleClient implements AutoCloseable {
    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_PORT = 8080;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 65_000;

    private final String host;
    private final int port;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;
    private volatile Socket socket;
    private BufferedReader reader;
    private PrintWriter writer;

    public ConsoleClient(String host, int port) {
        this(host, port, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    // Cho phép kiểm thử timeout ngắn mà không thay đổi cấu hình mặc định.
    ConsoleClient(String host, int port, int connectTimeoutMillis, int readTimeoutMillis) {
        if (host == null || host.isBlank()) throw new IllegalArgumentException("Địa chỉ máy chủ không được rỗng");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Cổng phải nằm trong khoảng 1–65535");
        if (connectTimeoutMillis <= 0 || readTimeoutMillis <= 0) {
            throw new IllegalArgumentException("Thời gian chờ phải lớn hơn 0");
        }
        this.host = host.strip();
        this.port = port;
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    /** Mở kết nối UTF-8; thất bại sẽ đóng socket và giữ nguyên nguyên nhân lỗi. */
    public void connect() {
        if (socket != null) throw new IllegalStateException("Client đã có kết nối, hãy ngắt trước khi kết nối lại");
        Socket connection = new Socket();
        socket = connection;
        try {
            connection.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
            connection.setSoTimeout(readTimeoutMillis);
            reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
            writer = new PrintWriter(new OutputStreamWriter(connection.getOutputStream(), StandardCharsets.UTF_8), true);
        } catch (IOException e) {
            disconnect();
            throw new UncheckedIOException("Không thể kết nối tới " + host + ":" + port + ": " + e.getMessage(), e);
        }
    }

    /**
     * Gửi đúng một dòng, trả nguyên phản hồi OK/ERR của server.
     * Dữ liệu không hợp lệ bị từ chối tại client để không làm lệch giao thức.
     */
    public String sendRequest(String rawLine) {
        BufferedReader input = reader;
        PrintWriter output = writer;
        if (socket == null || input == null || output == null) {
            throw new IllegalStateException("Client chưa kết nối tới máy chủ");
        }
        if (rawLine == null || rawLine.contains("\r") || rawLine.contains("\n")) {
            throw new IllegalArgumentException("Mỗi yêu cầu phải là một dòng, không chứa CR/LF");
        }
        if (rawLine.length() > ProtocolParser.MAX_LINE_LENGTH) {
            throw new IllegalArgumentException("Dòng lệnh không được vượt quá " + ProtocolParser.MAX_LINE_LENGTH + " ký tự");
        }
        try {
            output.println(rawLine);
            if (output.checkError()) throw new IOException("Không thể gửi lệnh tới máy chủ");
            String response = input.readLine();
            if (response == null) throw new EOFException("Máy chủ đã đóng kết nối");
            return response;
        } catch (IOException e) {
            disconnect();
            throw new UncheckedIOException("Không nhận được phản hồi từ máy chủ: " + e.getMessage(), e);
        }
    }

    /** Đọc bàn phím và hiển thị phản hồi; không đóng System.in, System.out hoặc System.err. */
    public void startInteractiveLoop() {
        BufferedReader keyboard = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter output = new PrintWriter(System.out, true, StandardCharsets.UTF_8);
        PrintWriter errors = new PrintWriter(System.err, true, StandardCharsets.UTF_8);
        startInteractiveLoop(keyboard, output, errors);
    }

    // Tách luồng console khỏi luồng socket để kiểm thử bằng dữ liệu nhập xác định.
    void startInteractiveLoop(BufferedReader keyboard, PrintWriter output, PrintWriter errors) {
        try {
            if (socket == null) connect();
            output.println("Đã kết nối tới " + host + ":" + port);
            output.println("Nhập lệnh, QUIT/EXIT để thoát.");
            while (true) {
                output.print("> ");
                output.flush();
                String line = keyboard.readLine();
                if (line == null) break;
                String command = line.strip();
                if (command.equalsIgnoreCase("QUIT") || command.equalsIgnoreCase("EXIT")) break;
                try {
                    output.println(sendRequest(line));
                } catch (IllegalArgumentException e) {
                    errors.println(e.getMessage());
                    errors.flush();
                }
            }
            output.println("Đã ngắt kết nối.");
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("Không thể đọc dữ liệu bàn phím", e);
        } finally {
            disconnect();
        }
    }

    /** Đóng socket đồng thời đóng hai luồng mạng; có thể gọi nhiều lần. */
    public void disconnect() {
        Socket connection = socket;
        socket = null;
        reader = null;
        writer = null;
        if (connection == null) return;
        try {
            connection.close();
        } catch (IOException e) {
            System.err.println("Không thể đóng kết nối: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        disconnect();
    }

    /** Chạy với host/port mặc định hoặc ConsoleClient [host] [port]. */
    public static void main(String[] args) {
        try {
            if (args.length > 2) throw new IllegalArgumentException("Cú pháp: ConsoleClient [host] [port]");
            String host = args.length > 0 ? args[0] : DEFAULT_HOST;
            int port = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_PORT;
            try (ConsoleClient client = new ConsoleClient(host, port)) {
                Runtime.getRuntime().addShutdownHook(new Thread(client::disconnect, "console-client-shutdown"));
                client.startInteractiveLoop();
            }
        } catch (IllegalArgumentException | IllegalStateException | UncheckedIOException e) {
            new PrintWriter(System.err, true, StandardCharsets.UTF_8).println(e.getMessage());
            System.exit(1);
        }
    }
}
