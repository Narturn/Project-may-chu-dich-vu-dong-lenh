package luutru;

import nghiepvu.MetricsSnapshot;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** F12: đọc/ghi CSV UTF-8 qua MetricsSnapshot, không thao tác trực tiếp bộ đếm trong RAM. */
public class MetricsRepository {
    public static final String CSV_HEADER = "MetricType,Key,Value,LastUpdated";
    private final Path csvPath;

    public MetricsRepository(Path csvPath) {
        if (csvPath == null) throw new IllegalArgumentException("Đường dẫn CSV không được null");
        this.csvPath = csvPath;
    }

    /** Ghi tệp tạm cùng thư mục, đóng writer rồi mới thay thế tệp CSV cũ. */
    public void save(MetricsSnapshot snapshot) {
        if (snapshot == null) throw new IllegalArgumentException("Snapshot không được null");
        Map<String, Integer> commands = new TreeMap<>();
        for (var entry : snapshot.commandCounts().entrySet()) {
            String command = normalizeCommand(entry.getKey());
            if (commands.putIfAbsent(command, entry.getValue()) != null) {
                throw new IllegalArgumentException("Tên lệnh thống kê bị trùng: " + command);
            }
        }
        Path temporary = null;
        try {
            Path destination = csvPath.toAbsolutePath().normalize();
            Files.createDirectories(destination.getParent());
            temporary = Files.createTempFile(destination.getParent(), ".metrics-", ".tmp");
            try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                writer.write(CSV_HEADER + "\n");
                writeRow(writer, "CONNECTION", "TOTAL", snapshot.totalConnections(), snapshot.capturedAt());
                for (var entry : commands.entrySet()) {
                    writeRow(writer, "COMMAND", entry.getKey(), entry.getValue(), snapshot.capturedAt());
                }
            }
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Không thể lưu thống kê: " + csvPath, e);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException e) {
                    System.err.println("Không thể xóa tệp tạm: " + temporary + ": " + e.getMessage());
                }
            }
        }
    }

    /**
     * Chỉ trả Optional.empty() khi chưa có tệp. Tệp hỏng hoặc không đọc được phải báo lỗi.
     * Không khôi phục activeConnections vì các socket của phiên trước không còn tồn tại.
     */
    public Optional<MetricsSnapshot> load() {
        try (BufferedReader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header != null && header.startsWith("\uFEFF")) header = header.substring(1);
            if (!CSV_HEADER.equals(header)) throw invalidData(1, "Thiếu hoặc sai tiêu đề CSV");
            Integer total = null;
            Map<String, Integer> commands = new HashMap<>();
            LocalDateTime latest = null;
            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                CsvMetric row = parseRow(line, ++lineNumber);
                switch (row.type()) {
                    case "CONNECTION" -> {
                        if (!row.key().equals("TOTAL") || total != null) {
                            throw invalidData(lineNumber, "Chỉ chấp nhận một dòng CONNECTION,TOTAL");
                        }
                        total = row.value();
                    }
                    case "COMMAND" -> {
                        if (commands.putIfAbsent(row.key(), row.value()) != null) {
                            throw invalidData(lineNumber, "Tên lệnh thống kê bị trùng: " + row.key());
                        }
                    }
                    default -> throw invalidData(lineNumber, "Loại thống kê không hợp lệ: " + row.type());
                }
                if (latest == null || row.updatedAt().isAfter(latest)) latest = row.updatedAt();
            }
            if (total == null) throw invalidData(lineNumber, "Thiếu dòng CONNECTION,TOTAL");
            return Optional.of(new MetricsSnapshot(total, 0, commands, latest));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("Không thể nạp thống kê: " + csvPath + ": " + e.getMessage(), e);
        }
    }

    public Path getCsvPath() {
        return csvPath;
    }

    private static String normalizeCommand(String command) {
        if (command == null || command.isBlank() || command.contains("\r") || command.contains("\n")) {
            throw new IllegalArgumentException("Tên lệnh thống kê phải có nội dung và không được xuống dòng");
        }
        return command.strip().toUpperCase(Locale.ROOT);
    }

    private static void writeRow(BufferedWriter writer, String type, String key, int value,
                                 LocalDateTime updatedAt) throws IOException {
        // Escape dấu nháy theo CSV; tên lệnh có dấu phẩy vẫn được đọc lại chính xác.
        if (key.contains(",") || key.contains("\"")) key = "\"" + key.replace("\"", "\"\"") + "\"";
        writer.write(type + "," + key + "," + value + "," + updatedAt + "\n");
    }

    private static CsvMetric parseRow(String line, int lineNumber) throws IOException {
        try {
            List<String> fields = splitCsvLine(line);
            if (fields.size() != 4) throw new IllegalArgumentException("Mỗi dòng phải có đúng 4 cột");
            String type = fields.get(0);
            String key = type.equals("COMMAND") ? normalizeCommand(fields.get(1)) : fields.get(1);
            int value = Integer.parseInt(fields.get(2));
            if (value < 0) throw new IllegalArgumentException("Bộ đếm không được âm");
            return new CsvMetric(type, key, value, LocalDateTime.parse(fields.get(3)));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new IOException("CSV lỗi tại dòng " + lineNumber + ": " + e.getMessage(), e);
        }
    }

    /** Tách một dòng CSV, hỗ trợ dấu phẩy trong cột được bao bằng nháy kép. */
    private static List<String> splitCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean quoteClosed = false;
        for (int i = 0; i < line.length(); i++) {
            char character = line.charAt(i);
            if (quoted) {
                if (character == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                        quoteClosed = true;
                    }
                } else {
                    field.append(character);
                }
            } else if (character == ',') {
                fields.add(field.toString());
                field.setLength(0);
                quoteClosed = false;
            } else if (character == '"' && field.isEmpty() && !quoteClosed) {
                quoted = true;
            } else {
                if (character == '"' || quoteClosed) throw new IllegalArgumentException("Sai vị trí dấu nháy CSV");
                field.append(character);
            }
        }
        if (quoted) throw new IllegalArgumentException("Dấu nháy CSV chưa được đóng");
        fields.add(field.toString());
        return fields;
    }

    private static IOException invalidData(int lineNumber, String message) {
        return new IOException("CSV lỗi tại dòng " + lineNumber + ": " + message);
    }

    private record CsvMetric(String type, String key, int value, LocalDateTime updatedAt) { }
}
