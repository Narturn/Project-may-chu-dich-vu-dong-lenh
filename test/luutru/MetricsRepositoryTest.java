package luutru;

import nghiepvu.MetricsSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MetricsRepositoryTest {
    private static final String HEADER = "MetricType,Key,Value,LastUpdated\n";
    private static final String TOTAL = "CONNECTION,TOTAL,4,2026-11-21T10:00:00\n";
    private static final LocalDateTime TIME = LocalDateTime.of(2026, 11, 21, 10, 0);
    @TempDir Path directory;

    @Test
    void missingFileReturnsEmptyWithoutCreatingData() {
        Path file = directory.resolve("new/metrics.csv");
        assertTrue(new MetricsRepository(file).load().isEmpty());
        assertFalse(Files.exists(file));
    }

    @Test
    void savesAndLoadsUtf8QuotedCommandNamesWithoutRestoringActiveConnections() throws Exception {
        Path file = directory.resolve("metrics.csv");
        MetricsRepository repository = new MetricsRepository(file);
        Map<String, Integer> commands = Map.of("ECHO", 2, "TÊN,\"LỆNH\"", 3);
        repository.save(new MetricsSnapshot(4, 2, commands, TIME));
        MetricsSnapshot loaded = repository.load().orElseThrow();
        assertEquals(4, loaded.totalConnections());
        assertEquals(0, loaded.activeConnections());
        assertEquals(commands, loaded.commandCounts());
        assertEquals(TIME, loaded.capturedAt());
        assertTrue(Files.readString(file).startsWith(HEADER));
        assertTrue(Files.readString(file).contains("TÊN"));
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count(), "Không để sót tệp tạm sau khi lưu");
        }
    }

    @Test
    void createsParentDirectoriesAndRoundTripsEmptyCounters() {
        MetricsRepository repository = new MetricsRepository(directory.resolve("new/data/metrics.csv"));
        repository.save(new MetricsSnapshot(0, 0, Map.of(), TIME));
        assertEquals(new MetricsSnapshot(0, 0, Map.of(), TIME), repository.load().orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "wrong header\n", "MetricType,Key,Value,LastUpdated\n"})
    void rejectsEmptyWrongHeaderAndMissingTotal(String contents) throws Exception {
        Path file = directory.resolve("metrics.csv");
        Files.writeString(file, contents);
        assertThrows(UncheckedIOException.class, () -> new MetricsRepository(file).load());
        assertEquals(contents, Files.readString(file));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "UNKNOWN,TIME,1,2026-11-21T10:00:00",
        "CONNECTION,ACTIVE,1,2026-11-21T10:00:00",
        "CONNECTION,TOTAL,1,2026-11-21T10:00:00",
        "COMMAND,,1,2026-11-21T10:00:00",
        "COMMAND,TIME,-1,2026-11-21T10:00:00",
        "COMMAND,TIME,2147483648,2026-11-21T10:00:00",
        "COMMAND,TIME,abc,2026-11-21T10:00:00",
        "COMMAND,TIME,1,not-a-date",
        "COMMAND,TIME,1",
        "COMMAND,\"TIME,1,2026-11-21T10:00:00",
        "COMMAND,TI\"ME,1,2026-11-21T10:00:00",
        "COMMAND,\"TIME\"bad,1,2026-11-21T10:00:00"
    })
    void rejectsMalformedRowsWithLineNumber(String row) throws Exception {
        Path file = directory.resolve("metrics.csv");
        Files.writeString(file, HEADER + TOTAL + row + "\n");
        UncheckedIOException error = assertThrows(UncheckedIOException.class, () -> new MetricsRepository(file).load());
        assertTrue(error.getCause().getMessage().contains("dòng 3"), error.toString());
    }

    @Test
    void rejectsDuplicateCommandsAfterNormalization() throws Exception {
        Path file = directory.resolve("metrics.csv");
        Files.writeString(file, HEADER + TOTAL
                + "COMMAND,TIME,1,2026-11-21T10:00:00\nCOMMAND,time,2,2026-11-21T10:00:00\n");
        assertThrows(UncheckedIOException.class, () -> new MetricsRepository(file).load());
    }

    @Test
    void acceptsWindowsBomAndUsesLatestRowTimestamp() throws Exception {
        Path file = directory.resolve("metrics.csv");
        Files.writeString(file, "\uFEFF" + HEADER + TOTAL + "COMMAND,time,1,2026-11-21T11:00:00\n");
        MetricsSnapshot loaded = new MetricsRepository(file).load().orElseThrow();
        assertEquals(Map.of("TIME", 1), loaded.commandCounts());
        assertEquals(TIME.plusHours(1), loaded.capturedAt());
    }

    @Test
    void invalidSnapshotDoesNotReplacePreviousData() throws Exception {
        Path file = directory.resolve("metrics.csv");
        MetricsRepository repository = new MetricsRepository(file);
        repository.save(new MetricsSnapshot(4, 0, Map.of("ECHO", 1), TIME));
        String original = Files.readString(file);
        assertThrows(IllegalArgumentException.class, () -> repository.save(null));
        assertThrows(IllegalArgumentException.class,
                () -> repository.save(new MetricsSnapshot(4, 0, Map.of("BAD\nNAME", 1), TIME)));
        assertThrows(IllegalArgumentException.class,
                () -> repository.save(new MetricsSnapshot(4, 0, Map.of("TIME", 1, "time", 2), TIME)));
        assertEquals(original, Files.readString(file));
    }

    @Test
    void reportsFileSystemErrorsWithoutDestroyingExistingTarget() throws Exception {
        Path blocked = Files.createDirectory(directory.resolve("metrics.csv"));
        Path guard = blocked.resolve("keep.txt");
        Files.writeString(guard, "giữ nguyên");
        MetricsRepository repository = new MetricsRepository(blocked);
        assertThrows(UncheckedIOException.class, repository::load);
        assertThrows(UncheckedIOException.class, () -> repository.save(new MetricsSnapshot(0, 0, Map.of(), TIME)));
        assertEquals("giữ nguyên", Files.readString(guard));
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count(), "Xóa tệp tạm cả khi thay thế tệp thất bại");
        }
    }

    @Test
    void preservesMaximumIntegerCounters() {
        MetricsRepository repository = new MetricsRepository(directory.resolve("metrics.csv"));
        repository.save(new MetricsSnapshot(Integer.MAX_VALUE, 0, Map.of("TIME", Integer.MAX_VALUE), TIME));
        assertEquals(Integer.MAX_VALUE, repository.load().orElseThrow().totalConnections());
        assertEquals(Integer.MAX_VALUE, repository.load().orElseThrow().commandCounts().get("TIME"));
    }
}
