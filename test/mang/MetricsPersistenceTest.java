package mang;

import luutru.MetricsRepository;
import nghiepvu.CommandDispatcher;
import nghiepvu.CommandRegistry;
import nghiepvu.EchoHandler;
import nghiepvu.MetricsCollector;
import nghiepvu.MetricsSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class MetricsPersistenceTest {
    @TempDir Path directory;

    @Test
    void restoresCountersAcrossServerRestartsAndSavesOnlyOnce() throws Exception {
        MetricsRepository repository = new MetricsRepository(directory.resolve("metrics.csv"));
        for (int run = 1; run <= 2; run++) {
            MetricsCollector metrics = new MetricsCollector();
            try (RunningServer server = new RunningServer(metrics, registry(), repository);
                 ConsoleClient client = new ConsoleClient("127.0.0.1", server.port)) {
                assertEquals(run - 1, metrics.getSnapshot().totalConnections());
                assertEquals(0, metrics.getSnapshot().activeConnections());
                client.connect();
                assertEquals("OK Xin chào", client.sendRequest("ECHO Xin chào"));
            }
            MetricsSnapshot saved = repository.load().orElseThrow();
            assertEquals(run, saved.totalConnections());
            assertEquals(0, saved.activeConnections());
            assertEquals(run, saved.commandCounts().get("ECHO"));
        }
    }

    @Test
    void corruptedDataPreventsStartupAndIsNotOverwritten() throws Exception {
        Path file = directory.resolve("metrics.csv");
        String broken = "dữ liệu bị hỏng";
        Files.writeString(file, broken);
        MetricsCollector metrics = new MetricsCollector();
        CommandServer server = new CommandServer(0, new CommandDispatcher(registry(), metrics), metrics,
                new MetricsRepository(file));
        assertThrows(UncheckedIOException.class, server::start);
        assertDoesNotThrow(server::stop);
        assertEquals(broken, Files.readString(file));
    }

    @Test
    void stoppingUnstartedServerDoesNotCreateStatisticsFile() {
        Path file = directory.resolve("metrics.csv");
        MetricsCollector metrics = new MetricsCollector();
        CommandServer server = new CommandServer(0, new CommandDispatcher(registry(), metrics), metrics,
                new MetricsRepository(file));
        server.stop();
        assertFalse(Files.exists(file));
    }

    @Test
    void savesOnlyAfterRunningHandlerHasFinished() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        MetricsCollector metrics = new MetricsCollector();
        CommandRegistry registry = registry();
        registry.register("WAIT", args -> {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Hết thời gian chờ test");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            metrics.recordCommand("AFTER_HANDLER");
            return "done";
        });
        MetricsRepository repository = new MetricsRepository(directory.resolve("metrics.csv"));
        ExecutorService tasks = Executors.newFixedThreadPool(2);
        try (RunningServer server = new RunningServer(metrics, registry, repository);
             ConsoleClient client = new ConsoleClient("127.0.0.1", server.port)) {
            client.connect();
            Future<String> reply = tasks.submit(() -> client.sendRequest("WAIT"));
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                Future<?> stopping = tasks.submit(server.server::stop);
                assertThrows(TimeoutException.class, () -> stopping.get(150, TimeUnit.MILLISECONDS));
                assertFalse(Files.exists(repository.getCsvPath()));
                release.countDown();
                stopping.get(3, TimeUnit.SECONDS);
                assertThrows(ExecutionException.class, () -> reply.get(2, TimeUnit.SECONDS));
                MetricsSnapshot saved = repository.load().orElseThrow();
                assertEquals(1, saved.commandCounts().get("AFTER_HANDLER"));
                assertEquals(0, saved.activeConnections());
                String contents = Files.readString(repository.getCsvPath());
                server.server.stop();
                assertEquals(contents, Files.readString(repository.getCsvPath()));
            } finally {
                release.countDown();
            }
        } finally {
            tasks.shutdownNow();
        }
    }

    @Test
    void mainLoadsAndShutdownHookSavesDefaultCsvAcrossJvmRestarts() throws Exception {
        Path file = directory.resolve("data/metrics.csv");
        for (int run = 1; run <= 2; run++) {
            try (ServerJvm server = new ServerJvm(directory);
                 ConsoleClient client = new ConsoleClient("127.0.0.1", server.port)) {
                client.connect();
                assertEquals("OK qua JVM", client.sendRequest("ECHO qua JVM"));
            }
            MetricsSnapshot saved = new MetricsRepository(file).load().orElseThrow();
            assertEquals(run, saved.totalConnections());
            assertEquals(run, saved.commandCounts().get("ECHO"));
            assertEquals(0, saved.activeConnections());
        }
    }

    private static CommandRegistry registry() {
        CommandRegistry registry = new CommandRegistry();
        registry.register("ECHO", new EchoHandler());
        return registry;
    }

    private static final class RunningServer implements AutoCloseable {
        final CommandServer server;
        final ExecutorService runner = Executors.newSingleThreadExecutor();
        final Future<?> task;
        final int port;

        RunningServer(MetricsCollector metrics, CommandRegistry registry, MetricsRepository repository) throws Exception {
            server = new CommandServer(0, new CommandDispatcher(registry, metrics), metrics, repository);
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

        @Override
        public void close() throws Exception {
            server.stop();
            try { task.get(3, TimeUnit.SECONDS); }
            finally { runner.shutdownNow(); }
        }
    }

    /** Tiến trình kiểm thử dùng main thật; một byte từ stdin yêu cầu JVM shutdown bình thường. */
    public static class ServerProcess {
        public static void main(String[] args) throws Exception {
            new Thread(() -> CommandServer.main(new String[] {"0"})).start();
            System.in.read();
            System.exit(0);
        }
    }

    private static final class ServerJvm implements AutoCloseable {
        final Process process;
        final ExecutorService reader = Executors.newSingleThreadExecutor();
        final BufferedReader output;
        final Path log;
        final int port;

        ServerJvm(Path directory) throws Exception {
            log = directory.resolve("server-errors.log");
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            String classPath = Path.of(CommandServer.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            process = new ProcessBuilder(java, "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-cp", classPath,
                    ServerProcess.class.getName()).directory(directory.toFile()).redirectError(log.toFile()).start();
            output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            try {
                String line = reader.submit(output::readLine).get(3, TimeUnit.SECONDS);
                assertNotNull(line, Files.readString(log));
                port = Integer.parseInt(line.substring(line.lastIndexOf(' ') + 1));
            } catch (Exception | AssertionError e) {
                process.destroyForcibly();
                process.waitFor(3, TimeUnit.SECONDS);
                reader.shutdownNow();
                throw e;
            }
        }

        @Override
        public void close() throws Exception {
            try {
                if (process.isAlive()) {
                    process.getOutputStream().write(1);
                    process.getOutputStream().flush();
                }
                assertTrue(process.waitFor(5, TimeUnit.SECONDS), "Shutdown chưa hoàn tất");
                assertEquals(0, process.exitValue(), Files.readString(log));
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    process.waitFor(3, TimeUnit.SECONDS);
                }
                output.close();
                reader.shutdownNow();
            }
        }
    }
}
