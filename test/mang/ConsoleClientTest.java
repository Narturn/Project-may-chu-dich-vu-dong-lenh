package mang;

import nghiepvu.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ConsoleClientTest {
    @Test
    void exchangesAllFiveCommandsWithRealServer() throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            client.connect();
            assertEquals("OK Xin chào Việt Nam", client.sendRequest("ECHO Xin chào Việt Nam"));
            assertEquals("OK LẬP TRÌNH JAVA", client.sendRequest("UPPER lập trình java"));
            assertEquals("OK 02:30:45", client.sendRequest("TIME"));
            assertEquals("OK 2026-11-21", client.sendRequest("DATE"));
            assertTrue(client.sendRequest("STATS").startsWith("OK "));
            assertEquals(5, server.metrics.getSnapshot().commandCounts().size());
        }
    }

    @Test
    void keepsConnectionAfterServerReturnsCommandErrors() throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            client.connect();
            assertTrue(client.sendRequest("").startsWith("ERR ERR_SYNTAX "));
            assertTrue(client.sendRequest("UNKNOWN").startsWith("ERR ERR_UNKNOWN_COMMAND "));
            assertTrue(client.sendRequest("UPPER").startsWith("ERR ERR_INVALID_ARGUMENT "));
            assertEquals("OK tiếp tục", client.sendRequest("ECHO tiếp tục"));
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"\n", "\r", "ECHO một\nDATE"})
    void rejectsInvalidRequestWithoutBreakingConnection(String line) throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            client.connect();
            assertThrows(IllegalArgumentException.class, () -> client.sendRequest(line));
            assertEquals("OK còn kết nối", client.sendRequest("ECHO còn kết nối"));
        }
    }

    @Test
    void rejectsOversizedRequestBeforeSendingIt() throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            client.connect();
            assertThrows(IllegalArgumentException.class, () -> client.sendRequest("x".repeat(4097)));
            assertEquals("OK không bị ngắt", client.sendRequest("ECHO không bị ngắt"));
        }
    }

    @Test
    void requiresConnectionAndSupportsReconnectAfterDisconnect() throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            assertThrows(IllegalStateException.class, () -> client.sendRequest("TIME"));
            client.connect();
            assertThrows(IllegalStateException.class, client::connect);
            assertEquals("OK lần một", client.sendRequest("ECHO lần một"));
            client.disconnect();
            assertDoesNotThrow(client::disconnect);
            assertThrows(IllegalStateException.class, () -> client.sendRequest("TIME"));
            client.connect();
            assertEquals("OK lần hai", client.sendRequest("ECHO lần hai"));
        }
    }

    @Test
    void reportsConnectionRefusedAndCanCloseAfterFailure() throws Exception {
        int port;
        try (ServerSocket unused = new ServerSocket(0)) { port = unused.getLocalPort(); }
        try (ConsoleClient client = new ConsoleClient("127.0.0.1", port)) {
            UncheckedIOException error = assertThrows(UncheckedIOException.class, client::connect);
            assertInstanceOf(ConnectException.class, error.getCause());
            assertDoesNotThrow(client::disconnect);
            assertThrows(IllegalStateException.class, () -> client.sendRequest("TIME"));
        }
    }

    @Test
    void detectsServerClosingWhileWaitingForReply() throws Exception {
        try (StubServer server = new StubServer(socket -> {
            BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            assertEquals("TIME", input.readLine());
            // Đóng socket mà không trả lời để mô phỏng mất kết nối.
        }); ConsoleClient client = new ConsoleClient("127.0.0.1", server.port())) {
            client.connect();
            UncheckedIOException error = assertThrows(UncheckedIOException.class, () -> client.sendRequest("TIME"));
            assertInstanceOf(EOFException.class, error.getCause());
            assertThrows(IllegalStateException.class, () -> client.sendRequest("DATE"));
        }
    }

    @Test
    void timesOutWhenServerDoesNotReplyAndClosesConnection() throws Exception {
        try (StubServer server = new StubServer(socket -> {
            BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            assertEquals("TIME", input.readLine());
            assertEquals(-1, input.read(), "Client phải đóng kết nối sau timeout");
        }); ConsoleClient client = new ConsoleClient("127.0.0.1", server.port(), 1000, 150)) {
            client.connect();
            UncheckedIOException error = assertThrows(UncheckedIOException.class, () -> client.sendRequest("TIME"));
            assertInstanceOf(SocketTimeoutException.class, error.getCause());
            assertThrows(IllegalStateException.class, () -> client.sendRequest("DATE"));
        }
    }

    @Test
    void disconnectUnblocksPendingReadForShutdownCleanup() throws Exception {
        CountDownLatch waiting = new CountDownLatch(1);
        ExecutorService runner = Executors.newSingleThreadExecutor();
        try (StubServer server = new StubServer(socket -> {
            BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            assertEquals("TIME", input.readLine());
            waiting.countDown();
            assertEquals(-1, input.read());
        }); ConsoleClient client = new ConsoleClient("127.0.0.1", server.port())) {
            client.connect();
            Future<String> response = runner.submit(() -> client.sendRequest("TIME"));
            assertTrue(waiting.await(2, TimeUnit.SECONDS));
            client.disconnect();
            ExecutionException error = assertThrows(ExecutionException.class, () -> response.get(2, TimeUnit.SECONDS));
            assertInstanceOf(UncheckedIOException.class, error.getCause());
        } finally {
            runner.shutdownNow();
        }
    }
    @ParameterizedTest
    @ValueSource(strings = {"QUIT", "exit", "  QuIt  "})
    void interactiveLoopExitsLocallyWithoutSendingQuitOrFollowingCommands(String quit) throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            StringWriter output = new StringWriter();
            StringWriter errors = new StringWriter();
            BufferedReader input = new BufferedReader(new StringReader("ECHO Xin chào\n" + quit + "\nECHO không gửi\n"));
            client.startInteractiveLoop(input, new PrintWriter(output, true), new PrintWriter(errors, true));
            assertTrue(output.toString().contains("OK Xin chào"));
            assertFalse(output.toString().contains("ERR ERR_UNKNOWN_COMMAND"));
            assertEquals("", errors.toString());
            assertEquals(1, server.metrics.getSnapshot().commandCounts().get("ECHO"));
            assertFalse(server.metrics.getSnapshot().commandCounts().containsKey("QUIT"));
            assertThrows(IllegalStateException.class, () -> client.sendRequest("TIME"));
            assertDoesNotThrow(input::ready, "Client không đóng luồng nhập thuộc bên gọi");
        }
    }

    @Test
    void interactiveLoopHandlesEofAndShowsServerErrors() throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            StringWriter output = new StringWriter();
            StringWriter errors = new StringWriter();
            BufferedReader input = new BufferedReader(new StringReader("\nUPPER\nECHO cuối\n"));
            client.startInteractiveLoop(input, new PrintWriter(output, true), new PrintWriter(errors, true));
            assertTrue(output.toString().contains("ERR ERR_SYNTAX"));
            assertTrue(output.toString().contains("ERR ERR_INVALID_ARGUMENT"));
            assertTrue(output.toString().contains("OK cuối"));
            assertThrows(IllegalStateException.class, () -> client.sendRequest("TIME"));
        }
    }

    @Test
    void interactiveLoopContinuesAfterLocallyInvalidInput() throws Exception {
        try (RunningServer server = new RunningServer(); ConsoleClient client = server.client()) {
            StringWriter output = new StringWriter();
            StringWriter errors = new StringWriter();
            BufferedReader input = new BufferedReader(new StringReader("x".repeat(4097) + "\nECHO hợp lệ\n"));
            client.startInteractiveLoop(input, new PrintWriter(output, true), new PrintWriter(errors, true));
            assertTrue(errors.toString().contains("4096"));
            assertTrue(output.toString().contains("OK hợp lệ"));
        }
    }

    @Test
    void validatesHostPortAndTimeouts() {
        assertThrows(IllegalArgumentException.class, () -> new ConsoleClient(null, 8080));
        assertThrows(IllegalArgumentException.class, () -> new ConsoleClient(" \t ", 8080));
        assertThrows(IllegalArgumentException.class, () -> new ConsoleClient("localhost", 0));
        assertThrows(IllegalArgumentException.class, () -> new ConsoleClient("localhost", 65536));
        assertThrows(IllegalArgumentException.class, () -> new ConsoleClient("localhost", 8080, 0, 100));
        assertThrows(IllegalArgumentException.class, () -> new ConsoleClient("localhost", 8080, 100, 0));
    }

    @Test
    void commandLineClientWorksInSeparateJvmWithUtf8AndEof(@TempDir Path directory) throws Exception {
        try (RunningServer server = new RunningServer()) {
            Path log = directory.resolve("console.txt");
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            String classPath = Path.of(ConsoleClient.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            Process process = new ProcessBuilder(java, "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-cp", classPath,
                    ConsoleClient.class.getName(), "127.0.0.1", Integer.toString(server.port))
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                try (Writer keyboard = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)) {
                    keyboard.write("ECHO Xin chào\nUPPER việt nam\nSTATS\n");
                }
                assertTrue(process.waitFor(5, TimeUnit.SECONDS), "Client không thoát khi nhận EOF");
                String output = Files.readString(log);
                assertEquals(0, process.exitValue(), output);
                assertTrue(output.contains("OK Xin chào"), output);
                assertTrue(output.contains("OK VIỆT NAM"), output);
                assertEquals(1, server.metrics.getSnapshot().commandCounts().get("STATS"));
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    assertTrue(process.waitFor(3, TimeUnit.SECONDS));
                }
            }
        }
    }

    private static final class RunningServer implements AutoCloseable {
        final MetricsCollector metrics = new MetricsCollector();
        final CommandServer server;
        final ExecutorService runner = Executors.newSingleThreadExecutor();
        final Future<?> task;
        final int port;

        RunningServer() throws Exception {
            CommandRegistry registry = new CommandRegistry();
            TimeHandler time = new TimeHandler(Clock.fixed(Instant.parse("2026-11-21T02:30:45Z"), ZoneOffset.UTC));
            registry.register("TIME", time::handleTime);
            registry.register("DATE", time::handleDate);
            registry.register("ECHO", new EchoHandler());
            registry.register("UPPER", new UpperHandler());
            registry.register("STATS", new StatsHandler(metrics));
            server = new CommandServer(0, new CommandDispatcher(registry, metrics), metrics, null);
            task = runner.submit(server::start);
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (server.getPort() == 0 && !task.isDone() && System.nanoTime() < deadline) Thread.sleep(10);
                if (task.isDone()) task.get();
                port = server.getPort();
                assertNotEquals(0, port);
            } catch (Exception | AssertionError e) {
                close();
                throw e;
            }
        }

        ConsoleClient client() { return new ConsoleClient("127.0.0.1", port); }

        @Override
        public void close() throws Exception {
            server.stop();
            try { task.get(3, TimeUnit.SECONDS); }
            finally { runner.shutdownNow(); }
        }
    }

    @FunctionalInterface
    private interface Exchange { void run(Socket socket) throws IOException; }

    private static final class StubServer implements AutoCloseable {
        final ServerSocket listener = new ServerSocket(0);
        final ExecutorService runner = Executors.newSingleThreadExecutor();
        final Future<?> task;

        StubServer(Exchange exchange) throws IOException {
            task = runner.submit(() -> {
                try (Socket socket = listener.accept()) {
                    socket.setSoTimeout(3000);
                    exchange.run(socket);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }

        int port() { return listener.getLocalPort(); }

        @Override
        public void close() throws Exception {
            listener.close();
            try { task.get(3, TimeUnit.SECONDS); }
            finally { runner.shutdownNow(); }
        }
    }
}
