package nghiepvu;

import giaothuc.CommandException;
import giaothuc.ErrorCode;
import giaothuc.Request;

import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** F14 lưu lịch sử của một kết nối và xử lý lệnh HISTORY cho kết nối đó. */
public class SessionHistoryManager implements Function<String, String> {
    public static final String COMMAND_NAME = "HISTORY";
    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    private final Deque<Request> history = new ArrayDeque<>();
    private final int maxEntries;

    public SessionHistoryManager(int maxEntries) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("Số mục lịch sử phải lớn hơn 0");
        }
        this.maxEntries = maxEntries;
    }

    /** Ghi một lệnh đã thực thi thành công, bỏ mục cũ nhất nếu hàng đợi đầy. */
    public void recordCommand(Request request) {
        if (request == null) {
            throw new IllegalArgumentException("Request không được null");
        }
        if (COMMAND_NAME.equals(request.command())) {
            return;
        }
        if (history.size() == maxEntries) {
            history.removeFirst();
        }
        history.addLast(request);
    }

    /** Trả về bản sao chỉ đọc, theo thứ tự từ cũ đến mới. */
    public List<Request> getRecentCommands() {
        return List.copyOf(history);
    }

    public String formatHistory() {
        return history.stream()
                .map(SessionHistoryManager::formatEntry)
                .collect(Collectors.joining("\n", "[", "]"));
    }

    @Override
    public String apply(String args) {
        if (args != null && !args.isBlank()) {
            throw new CommandException(ErrorCode.ERR_INVALID_ARGUMENT, "HISTORY không nhận tham số");
        }
        return formatHistory();
    }

    private static String formatEntry(Request request) {
        String entry = request.timestamp().format(TIMESTAMP_FORMAT) + " " + request.command();
        if (!request.arguments().isEmpty()) {
            entry += " " + request.arguments();
        }
        return entry;
    }
}
