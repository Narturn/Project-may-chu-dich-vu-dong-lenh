package nghiepvu;

import giaothuc.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("F16 - Kiểm thử bộ xử lý lệnh trợ giúp HelpHandler")
class HelpHandlerTest {

    private CommandRegistry registry;
    private HelpHandler helpHandler;

    @BeforeEach
    void setUp() {
        registry = new CommandRegistry();
        helpHandler = new HelpHandler(registry);
    }

    @Test
    @DisplayName("Constructor từ chối CommandRegistry null bằng IllegalArgumentException")
    void constructorRejectsNullRegistry() {
        assertThrows(IllegalArgumentException.class, () -> new HelpHandler(null));
    }

    @Test
    @DisplayName("Registry rỗng vẫn trả về kết quả hợp lệ gồm các lệnh theo phiên EXIT, HISTORY và QUIT")
    void emptyRegistryReturnsSessionCommands() {
        assertEquals("Commands: EXIT, HISTORY, QUIT", helpHandler.apply(""));
    }

    @Test
    @DisplayName("Hiển thị đầy đủ danh sách lệnh chuẩn kèm cú pháp và sắp xếp theo thứ tự bảng chữ cái")
    void listsStandardCommandsWithSyntaxInAlphabeticalOrder() {
        TimeHandler timeHandler = new TimeHandler();
        MetricsCollector metrics = new MetricsCollector();
        registry.register("ECHO", new EchoHandler());
        registry.register("UPPER", new UpperHandler());
        registry.register("TIME", timeHandler::handleTime);
        registry.register("DATE", timeHandler::handleDate);
        registry.register("STATS", new StatsHandler(metrics));
        registry.register("CALC", new CalcHandler());
        registry.register("HELP", helpHandler);

        assertEquals(
                "Commands: CALC <expr>, DATE, ECHO <text>, EXIT, HELP, HISTORY, QUIT, STATS, TIME, UPPER <text>",
                helpHandler.apply("")
        );
    }

    @Test
    @DisplayName("Hiển thị động các lệnh mở rộng đăng ký sau khi HelpHandler đã được khởi tạo")
    void dynamicallyReflectsNewlyRegisteredCommands() {
        registry.register("ECHO", new EchoHandler());
        assertEquals("Commands: ECHO <text>, EXIT, HISTORY, QUIT", helpHandler.apply(""));

        // Đăng ký động lệnh mở rộng chưa có mô tả cú pháp riêng
        registry.register("PING", args -> "PONG");
        assertEquals("Commands: ECHO <text>, EXIT, HISTORY, PING, QUIT", helpHandler.apply(""));
    }

    @Test
    @DisplayName("Không lặp tên lệnh nếu registry cũng chứa lệnh trùng tên QUIT hoặc EXIT")
    void avoidsDuplicateCommandNamesWhenRegistryContainsSessionCommands() {
        registry.register("QUIT", args -> "BYE");
        registry.register("ECHO", new EchoHandler());

        assertEquals("Commands: ECHO <text>, EXIT, HISTORY, QUIT", helpHandler.apply(""));
    }

    @Test
    @DisplayName("Bỏ qua tham số null, rỗng hoặc tham số thừa mà không báo lỗi")
    void ignoresNullEmptyAndExtraArguments() {
        registry.register("TIME", args -> "12:00:00");
        String expected = "Commands: EXIT, HISTORY, QUIT, TIME";

        assertEquals(expected, helpHandler.apply(null));
        assertEquals(expected, helpHandler.apply(""));
        assertEquals(expected, helpHandler.apply("   "));
        assertEquals(expected, helpHandler.apply("all extra args"));
    }

    @Test
    @DisplayName("Tích hợp qua CommandDispatcher trả về KetQua.ThanhCong và tăng bộ đếm HELP")
    void integratesWithDispatcherAndRecordsHelpMetric() {
        MetricsCollector metrics = new MetricsCollector();
        registry.register("ECHO", new EchoHandler());
        registry.register("HELP", helpHandler);
        CommandDispatcher dispatcher = new CommandDispatcher(registry, metrics);

        KetQua ketQua = dispatcher.dispatch(Request.of("HELP", ""));
        assertInstanceOf(KetQua.ThanhCong.class, ketQua);
        assertEquals("Commands: ECHO <text>, EXIT, HELP, HISTORY, QUIT", ((KetQua.ThanhCong) ketQua).duLieu());
        assertEquals(1, metrics.getSnapshot().commandCounts().get("HELP"));
    }
}

