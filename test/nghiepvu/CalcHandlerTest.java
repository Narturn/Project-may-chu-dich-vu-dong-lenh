package nghiepvu;

import giaothuc.CommandException;
import giaothuc.ErrorCode;
import giaothuc.ProtocolParser;
import giaothuc.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("F13 - Kiểm thử bộ xử lý biểu thức toán học CalcHandler")
class CalcHandlerTest {

    private CalcHandler calcHandler;

    @BeforeEach
    void setUp() {
        calcHandler = new CalcHandler();
    }

    @Nested
    @DisplayName("Biểu thức hợp lệ: phép toán, độ ưu tiên, ngoặc, dấu một ngôi và ký pháp khoa học")
    class ValidExpressionsTests {

        @ParameterizedTest
        @CsvSource({
                "'1 + 2', '3'",
                "'10 - 3', '7'",
                "'4 * 5', '20'",
                "'15 / 3', '5'",
                "'2 + 3 * 4', '14'",
                "'20 - 12 / 4', '17'",
                "'10 - 3 - 2', '5'",
                "'24 / 6 / 2', '2'",
                "'(2 + 3) * 4', '20'",
                "'((1 + 2) * (3 + 4)) / 7', '3'",
                "'(((42)))', '42'",
                "'1+2*3', '7'",
                "'  10  +  ( 2 * 3 )  ', '16'",
                "'1.5 + 2.25', '3.75'",
                "'5 / 2', '2.5'",
                "'3 - 10', '-7'"
        })
        @DisplayName("Đánh giá chính xác các phép toán cơ bản, độ ưu tiên và dấu ngoặc")
        void evaluatesStandardExpressions(String expression, String expected) {
            assertEquals(expected, calcHandler.apply(expression));
        }

        @Test
        @DisplayName("Hỗ trợ khoảng trắng và tab xen kẽ trong biểu thức")
        void handlesTabsAndMixedWhitespace() {
            assertEquals("16", calcHandler.apply("\t 10 \t + \t ( 2 * 3 ) \t"));
        }

        @ParameterizedTest
        @CsvSource({
                "'-5 + 3', '-2'",
                "'(-2) * 4', '-8'",
                "'3 + (-5)', '-2'",
                "'(+5) * 2', '10'",
                "'+10 - 4', '6'",
                "'-(2 + 3)', '-5'",
                "'-(2 + 3) * 4', '-20'",
                "'0 * (-5)', '0'",
                "'(-0.0) + 0', '0'"
        })
        @DisplayName("Hỗ trợ dấu + và - một ngôi ở đầu biểu thức hoặc ngay sau dấu ngoặc mở, chuẩn hóa -0.0 thành 0")
        void evaluatesUnarySignExpressionsAndNormalizesNegativeZero(String expression, String expected) {
            assertEquals(expected, calcHandler.apply(expression));
        }

        @ParameterizedTest
        @CsvSource({
                "'1e308', '1.0E308'",
                "'1.5e-3', '0.0015'",
                "'2E5', '200000'",
                "'1.5e+2 + 50', '200'",
                "'2e3 * 1.5e-1', '300'",
                "'(-1.5e2) + 50', '-100'"
        })
        @DisplayName("Hỗ trợ ký pháp khoa học (scientific notation) với e/E và dấu + hoặc - trong phần mũ")
        void evaluatesScientificNotation(String expression, String expected) {
            assertEquals(expected, calcHandler.apply(expression));
        }

        @Test
        @DisplayName("Định dạng cẩn thận quanh biên giới hạn long (không làm tròn sai 2^63 thành Long.MAX_VALUE)")
        void formatsBoundaryAroundLongMaxAccurately() {
            // 2^63 = 9223372036854775808.0 vượt quá Long.MAX_VALUE (9223372036854775807)
            String resultAtTwoPow63 = calcHandler.apply("9223372036854775808");
            assertNotEquals(Long.toString(Long.MAX_VALUE), resultAtTwoPow63,
                    "2^63 không được ép kiểu sai thành Long.MAX_VALUE");
            assertEquals(Double.toString(9223372036854775808.0), resultAtTwoPow63);

            // -2^63 = Long.MIN_VALUE biểu diễn chính xác trong double và thuộc phạm vi long
            assertEquals(Long.toString(Long.MIN_VALUE), calcHandler.apply("-9223372036854775808"));
        }
    }

    @Nested
    @DisplayName("Lỗi tham số và tính toán (ERR_INVALID_ARGUMENT)")
    class InvalidArgumentErrorTests {

        @Test
        @DisplayName("Biểu thức null ném CommandException với ERR_INVALID_ARGUMENT")
        void rejectsNullExpression() {
            CommandException ex = assertThrows(CommandException.class, () -> calcHandler.apply(null));
            assertEquals(ErrorCode.ERR_INVALID_ARGUMENT, ex.getErrorCode());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "   ", "\t"})
        @DisplayName("Biểu thức rỗng hoặc chỉ chứa khoảng trắng ném ERR_INVALID_ARGUMENT")
        void rejectsBlankExpression(String blank) {
            CommandException ex = assertThrows(CommandException.class, () -> calcHandler.apply(blank));
            assertEquals(ErrorCode.ERR_INVALID_ARGUMENT, ex.getErrorCode());
        }

        @ParameterizedTest
        @ValueSource(strings = {"10 / 0", "0 / 0", "5 / (2 + 3 - 5)", "10 / 0.0"})
        @DisplayName("Chia cho 0 (trực tiếp hoặc gián tiếp) ném ERR_INVALID_ARGUMENT")
        void rejectsDivisionByZero(String expr) {
            CommandException ex = assertThrows(CommandException.class, () -> calcHandler.apply(expr));
            assertEquals(ErrorCode.ERR_INVALID_ARGUMENT, ex.getErrorCode());
        }

        @ParameterizedTest
        @ValueSource(strings = {"1e308 * 10", "1e308 + 1e308", "1e309", "-1e308 * 10"})
        @DisplayName("Tràn số thực (Infinity/NaN) ném ERR_INVALID_ARGUMENT")
        void rejectsNumericOverflow(String expr) {
            CommandException ex = assertThrows(CommandException.class, () -> calcHandler.apply(expr));
            assertEquals(ErrorCode.ERR_INVALID_ARGUMENT, ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("Lỗi cú pháp biểu thức (ERR_SYNTAX)")
    class SyntaxErrorTests {

        @ParameterizedTest
        @ValueSource(strings = {
                "(1 + 2",
                "1 + 2)",
                "((1 + 2)",
                "()",
                ")(",
                "2(3)",
                "(1 + 2)(3 + 4)",
                "(1 + 2) 3"
        })
        @DisplayName("Ngoặc không khớp, ngoặc rỗng hoặc thiếu toán tử cạnh ngoặc ném ERR_SYNTAX")
        void rejectsInvalidParentheses(String expr) {
            CommandException ex = assertThrows(CommandException.class, () -> calcHandler.apply(expr));
            assertEquals(ErrorCode.ERR_SYNTAX, ex.getErrorCode(), "Biểu thức: " + expr);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "1 + * 2",
                "1 * / 2",
                "1 + -2",
                "10 * -2",
                "--5",
                "+-5",
                "* 2",
                "/ 2",
                "1 +",
                "1 -",
                "+",
                "-",
                "(-)",
                "1 2"
        })
        @DisplayName("Toán tử đứng liền nhau ngoài ngoặc hoặc thiếu toán hạng ném ERR_SYNTAX")
        void rejectsInvalidOperators(String expr) {
            CommandException ex = assertThrows(CommandException.class, () -> calcHandler.apply(expr));
            assertEquals(ErrorCode.ERR_SYNTAX, ex.getErrorCode(), "Biểu thức: " + expr);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "1 + a",
                "abc",
                "2 ^ 3",
                "10 % 3",
                "1 @ 2",
                "1,5 + 2",
                "1.2.3 + 1",
                "5. + 1",
                "5.",
                ".",
                ".5 + 1",
                "1e",
                "1e+",
                "1e-",
                "1e2.5",
                "1e2e3",
                "1.e5",
                "12abc"
        })
        @DisplayName("Ký tự không hợp lệ hoặc định dạng số sai (1.2.3, 5., dấu chấm đơn lẻ, mũ sai) ném ERR_SYNTAX")
        void rejectsInvalidCharactersAndMalformedNumbers(String expr) {
            CommandException ex = assertThrows(CommandException.class, () -> calcHandler.apply(expr));
            assertEquals(ErrorCode.ERR_SYNTAX, ex.getErrorCode(), "Biểu thức: " + expr);
        }
    }

    @Nested
    @DisplayName("Tích hợp với tầng giao thức/điều phối và kiểm thử đồng thời")
    class IntegrationAndConcurrencyTests {

        @Test
        @DisplayName("Tích hợp ProtocolParser -> CommandDispatcher -> CalcHandler và MetricsCollector")
        void integratesWithParserDispatcherAndMetrics() {
            ProtocolParser parser = new ProtocolParser();
            CommandRegistry registry = new CommandRegistry();
            MetricsCollector metrics = new MetricsCollector();
            registry.register("CALC", calcHandler);
            CommandDispatcher dispatcher = new CommandDispatcher(registry, metrics);

            // Thực thi thành công: tăng bộ đếm CALC
            Request okReq = parser.parse("calc (2 + 3) * 4 - 10 / 2");
            KetQua okResult = dispatcher.dispatch(okReq);
            assertInstanceOf(KetQua.ThanhCong.class, okResult);
            assertEquals("15", ((KetQua.ThanhCong) okResult).duLieu());
            assertEquals(1, metrics.getSnapshot().commandCounts().get("CALC"));

            // Lỗi chia cho 0: trả KetQua.ThatBai(ERR_INVALID_ARGUMENT), không tăng bộ đếm
            KetQua divZero = dispatcher.dispatch(parser.parse("CALC 10 / 0"));
            assertInstanceOf(KetQua.ThatBai.class, divZero);
            assertEquals(ErrorCode.ERR_INVALID_ARGUMENT, ((KetQua.ThatBai) divZero).maLoi());

            // Lỗi cú pháp: trả KetQua.ThatBai(ERR_SYNTAX), không tăng bộ đếm
            KetQua badSyntax = dispatcher.dispatch(parser.parse("CALC 1 + * 2"));
            assertInstanceOf(KetQua.ThatBai.class, badSyntax);
            assertEquals(ErrorCode.ERR_SYNTAX, ((KetQua.ThatBai) badSyntax).maLoi());

            // Bộ đếm vẫn chỉ tính 1 lượt thành công
            assertEquals(1, metrics.getSnapshot().commandCounts().get("CALC"));
        }

        @Test
        @DisplayName("CalcHandler là stateless và an toàn khi nhiều luồng gọi đồng thời")
        void evaluatesConcurrentlyAcrossMultipleThreads() throws Exception {
            int threads = 8;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Callable<Void>> tasks = new ArrayList<>();
                for (int i = 1; i <= 40; i++) {
                    final int n = i;
                    tasks.add(() -> {
                        String expr = "(" + n + " + 10) * 2 - 4 / 2";
                        String expected = Integer.toString((n + 10) * 2 - 2);
                        assertEquals(expected, calcHandler.apply(expr));
                        return null;
                    });
                }
                List<Future<Void>> futures = pool.invokeAll(tasks);
                for (Future<Void> future : futures) {
                    future.get();
                }
            } finally {
                pool.shutdownNow();
            }
        }
    }
}

