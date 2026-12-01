package mang;

import nghiepvu.CalcHandler;
import nghiepvu.CommandDispatcher;
import nghiepvu.CommandRegistry;
import nghiepvu.EchoHandler;
import nghiepvu.HelpHandler;
import nghiepvu.MetricsCollector;
import nghiepvu.MetricsSnapshot;
import nghiepvu.StatsHandler;
import nghiepvu.TimeHandler;
import nghiepvu.UpperHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
@DisplayName("F16 - Kiểm thử tích hợp điều khiển phiên QUIT/EXIT và lệnh HELP qua Socket TCP")
class SessionControlTest {

    private CommandRegistry registry;
    private MetricsCollector metrics;
    private CommandDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        registry = new CommandRegistry();
        metrics = new MetricsCollector();
        TimeHandler timeHandler = new TimeHandler();
        registry.register("ECHO", new EchoHandler());
        registry.register("UPPER", new UpperHandler());
        registry.register("TIME", timeHandler::handleTime);
        registry.register("DATE", timeHandler::handleDate);
        registry.register("STATS", new StatsHandler(metrics));
        registry.register("CALC", new CalcHandler());
        registry.register("HELP", new HelpHandler(registry));
        dispatcher = new CommandDispatcher(registry, metrics);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUIT", "EXIT", "quit", "exit", "ExIt", "  QuIt  "})
    @DisplayName("QUIT/EXIT không phân biệt hoa thường trả về OK BYE, đóng phiên (EOF), giảm activeConnections và không tăng commandCounts")
    void quitAndExitReturnByeCloseSessionAndDoNotIncrementCommandCounts(String exitCommand) throws Exception {
        try (RunningServer server = startServer(2)) {
            try (Peer client = server.connect()) {
                assertEquals("OK xin chào", client.request("ECHO xin chào"));
                assertEquals(1, metrics.getSnapshot().activeConnections());

                // Gửi QUIT/EXIT -> phải nhận đủ "OK BYE" trước khi server đóng socket
                assertEquals("OK BYE", client.request(exitCommand));
                // Sau OK BYE, đọc tiếp phải gặp EOF (null) chứng tỏ server đã đóng phiên
                assertNull(client.read(), "Server phải đóng kết nối sau khi gửi OK BYE");
            }

            waitForActiveConnections(0);

            MetricsSnapshot snap = metrics.getSnapshot();
            assertEquals(1, snap.totalConnections());
            assertEquals(0, snap.activeConnections());
            assertEquals(1, snap.commandCounts().get("ECHO"));
            assertFalse(snap.commandCounts().containsKey("QUIT"), "QUIT không được ghi nhận vào commandCounts");
            assertFalse(snap.commandCounts().containsKey("EXIT"), "EXIT không được ghi nhận vào commandCounts");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUIT now", "EXIT 123", "quit extra arg", "ExIt  foo"})
    @DisplayName("QUIT/EXIT kèm tham số thừa trả về ERR_INVALID_ARGUMENT và giữ nguyên kết nối cho lệnh tiếp theo")
    void quitAndExitWithExtraArgumentsReturnInvalidArgumentAndKeepConnectionAlive(String invalidExit) throws Exception {
        try (RunningServer server = startServer(2); Peer client = server.connect()) {
            String errReply = client.request(invalidExit);
            assertTrue(errReply.startsWith("ERR ERR_INVALID_ARGUMENT "),
                    "Phản hồi phải là ERR_INVALID_ARGUMENT nhưng nhận được: " + errReply);

            // Kết nối vẫn còn hoạt động: gửi tiếp ECHO và HELP bình thường
            assertEquals("OK vẫn kết nối", client.request("ECHO vẫn kết nối"));
            String helpReply = client.request("HELP");
            assertEquals(
                    "OK Commands: CALC <expr>, DATE, ECHO <text>, EXIT, HELP, HISTORY, QUIT, STATS, TIME, UPPER <text>",
                    helpReply
            );

            MetricsSnapshot snap = metrics.getSnapshot();
            assertEquals(1, snap.activeConnections());
            assertEquals(1, snap.commandCounts().get("ECHO"));
            assertEquals(1, snap.commandCounts().get("HELP"));
            assertFalse(snap.commandCounts().containsKey("QUIT"));
            assertFalse(snap.commandCounts().containsKey("EXIT"));

            // Sau đó vẫn thoát bình thường bằng QUIT không tham số
            assertEquals("OK BYE", client.request("QUIT"));
            assertNull(client.read());
        }
    }

    @Test
    @DisplayName("Lệnh HELP trả về OK kèm danh sách lệnh, tăng bộ đếm HELP và giữ kết nối mở")
    void helpReturnsOkIncrementsMetricsAndKeepsConnectionOpen() throws Exception {
        try (RunningServer server = startServer(2); Peer client = server.connect()) {
            String helpReply = client.request("help");
            assertEquals(
                    "OK Commands: CALC <expr>, DATE, ECHO <text>, EXIT, HELP, HISTORY, QUIT, STATS, TIME, UPPER <text>",
                    helpReply
            );
            assertEquals("OK tiếp tục", client.request("ECHO tiếp tục"));

            MetricsSnapshot snap = metrics.getSnapshot();
            assertEquals(1, snap.commandCounts().get("HELP"));
            assertEquals(1, snap.commandCounts().get("ECHO"));
        }
    }

    @Test
    @DisplayName("Một client gửi QUIT không ảnh hưởng client đang kết nối khác và server vẫn nhận kết nối mới")
    void oneClientQuittingDoesNotAffectOtherClientsOrNewConnections() throws Exception {
        try (RunningServer server = startServer(3)) {
            try (Peer client1 = server.connect(); Peer client2 = server.connect()) {
                assertEquals("OK c1", client1.request("ECHO c1"));
                assertEquals("OK c2", client2.request("ECHO c2"));
                assertEquals(2, metrics.getSnapshot().activeConnections());

                // Client 1 thoát phiên bằng QUIT
                assertEquals("OK BYE", client1.request("QUIT"));
                assertNull(client1.read());
                waitForActiveConnections(1);

                // Client 2 vẫn hoạt động bình thường
                assertEquals("OK c2 còn sống", client2.request("ECHO c2 còn sống"));
                assertEquals(1, metrics.getSnapshot().activeConnections());

                // Client 3 kết nối mới bình thường sau khi Client 1 đã thoát
                try (Peer client3 = server.connect()) {
                    assertEquals("OK c3 mới vào", client3.request("ECHO c3 mới vào"));
                    assertEquals(2, metrics.getSnapshot().activeConnections());
                    assertEquals("OK BYE", client3.request("EXIT"));
                    assertNull(client3.read());
                }

                waitForActiveConnections(1);
                assertEquals("OK BYE", client2.request("QUIT"));
                assertNull(client2.read());
            }

            waitForActiveConnections(0);
            MetricsSnapshot finalSnap = metrics.getSnapshot();
            assertEquals(3, finalSnap.totalConnections());
            assertEquals(0, finalSnap.activeConnections());
            assertEquals(4, finalSnap.commandCounts().get("ECHO"));
            assertFalse(finalSnap.commandCounts().containsKey("QUIT"));
            assertFalse(finalSnap.commandCounts().containsKey("EXIT"));
        }
    }

    private void waitForActiveConnections(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (metrics.getSnapshot().activeConnections() != expected && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(expected, metrics.getSnapshot().activeConnections());
    }

    private RunningServer startServer(int workers) throws Exception {
        return new RunningServer(new CommandServer(0, workers, 5000, dispatcher, metrics, null));
    }

    private static final class RunningServer implements AutoCloseable {
        final CommandServer server;
        final ExecutorService runner = Executors.newSingleThreadExecutor();
        final Future<?> task;
        final int port;

        RunningServer(CommandServer server) throws Exception {
            this.server = server;
            task = runner.submit(server::start);
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (server.getPort() == 0 && !task.isDone() && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                }
                if (task.isDone()) {
                    task.get();
                }
                port = server.getPort();
                assertNotEquals(0, port, "Server chưa mở cổng");
            } catch (Exception | AssertionError e) {
                close();
                throw e;
            }
        }

        Peer connect() throws IOException {
            return new Peer(port);
        }

        @Override
        public void close() throws Exception {
            server.stop();
            try {
                task.get(3, TimeUnit.SECONDS);
            } finally {
                runner.shutdownNow();
            }
        }
    }

    private static final class Peer implements AutoCloseable {
        final Socket socket;
        final BufferedReader reader;
        final Writer writer;

        Peer(int port) throws IOException {
            socket = new Socket("127.0.0.1", port);
            socket.setSoTimeout(4000);
            reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
        }

        void send(String text) throws IOException {
            writer.write(text);
            writer.flush();
        }

        String read() throws IOException {
            return reader.readLine();
        }

        String request(String line) throws IOException {
            send(line + "\n");
            return read();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}

