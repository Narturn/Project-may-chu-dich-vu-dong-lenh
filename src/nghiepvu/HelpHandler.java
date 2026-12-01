package nghiepvu;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Bộ xử lý lệnh HELP (F16 - Tính năng mở rộng), liệt kê danh sách lệnh được hỗ trợ từ registry
 * cùng các lệnh theo phiên HISTORY, QUIT và EXIT bằng Java Streams API.
 */
public class HelpHandler implements Function<String, String> {

    private static final Set<String> SESSION_COMMANDS = Set.of(
            "QUIT", "EXIT", SessionHistoryManager.COMMAND_NAME);

    private static final Map<String, String> COMMAND_SYNTAX = Map.of(
            "CALC", "CALC <expr>",
            "DATE", "DATE",
            "ECHO", "ECHO <text>",
            "HELP", "HELP",
            "STATS", "STATS",
            "TIME", "TIME",
            "UPPER", "UPPER <text>",
            "QUIT", "QUIT",
            "EXIT", "EXIT"
    );

    private final CommandRegistry registry;

    public HelpHandler(CommandRegistry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("CommandRegistry không được null");
        }
        this.registry = registry;
    }

    @Override
    public String apply(String args) {
        String commandList = Stream.concat(registry.getSupportedCommands().stream(), SESSION_COMMANDS.stream())
                .distinct()
                .sorted()
                .map(cmd -> COMMAND_SYNTAX.getOrDefault(cmd, cmd))
                .collect(Collectors.joining(", "));
        return "Commands: " + commandList;
    }
}

