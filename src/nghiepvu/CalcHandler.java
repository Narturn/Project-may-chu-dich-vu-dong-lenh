package nghiepvu;

import giaothuc.CommandException;
import giaothuc.ErrorCode;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Queue;
import java.util.function.Function;

/**
 * Bộ xử lý lệnh CALC (F13 - Tính năng mở rộng), tính toán giá trị biểu thức số học
 * bằng thuật toán Shunting-yard và đánh giá ký pháp hậu tố thuần Java.
 * Class hoàn toàn không lưu trạng thái (stateless) nên an toàn luồng tuyệt đối.
 */
public class CalcHandler implements Function<String, String> {

    private static final double MIN_EXACT_LONG = -0x1.0p63; // -2^63 == Long.MIN_VALUE
    private static final double UPPER_BOUND_LONG = 0x1.0p63; // 2^63 == Long.MAX_VALUE + 1

    public CalcHandler() {
    }

    @Override
    public String apply(String expr) {
        if (expr == null || expr.isBlank()) {
            throw new CommandException(ErrorCode.ERR_INVALID_ARGUMENT,
                    "Biểu thức tính toán không được để trống");
        }
        double result = evaluatePostfix(expr);
        if (Double.isNaN(result) || Double.isInfinite(result)) {
            throw new CommandException(ErrorCode.ERR_INVALID_ARGUMENT,
                    "Kết quả tính toán bị tràn số hoặc không xác định");
        }
        return formatResult(result);
    }

    /**
     * Đánh giá biểu thức số học theo ký pháp hậu tố (thuật toán Shunting-yard).
     *
     * @param expr biểu thức số học dạng trung tố
     * @return kết quả số thực
     */
    private double evaluatePostfix(String expr) {
        Queue<String> postfix = toPostfix(expr);
        Deque<Double> values = new ArrayDeque<>();

        while (!postfix.isEmpty()) {
            String token = postfix.poll();
            if (token.length() == 1 && isOperator(token.charAt(0))) {
                if (values.size() < 2) {
                    throw new CommandException(ErrorCode.ERR_SYNTAX, "Biểu thức thiếu toán hạng");
                }
                double right = values.pop();
                double left = values.pop();
                char op = token.charAt(0);
                if (op == '/' && right == 0.0) {
                    throw new CommandException(ErrorCode.ERR_INVALID_ARGUMENT, "Không thể chia cho 0");
                }
                double computed = switch (op) {
                    case '+' -> left + right;
                    case '-' -> left - right;
                    case '*' -> left * right;
                    case '/' -> left / right;
                    default -> throw new CommandException(ErrorCode.ERR_SYNTAX,
                            "Toán tử không hỗ trợ: " + op);
                };
                if (Double.isNaN(computed) || Double.isInfinite(computed)) {
                    throw new CommandException(ErrorCode.ERR_INVALID_ARGUMENT,
                            "Kết quả tính toán bị tràn số");
                }
                values.push(computed);
            } else {
                double number;
                try {
                    number = Double.parseDouble(token);
                } catch (NumberFormatException e) {
                    throw new CommandException(ErrorCode.ERR_SYNTAX, "Số không hợp lệ: " + token, e);
                }
                if (Double.isNaN(number) || Double.isInfinite(number)) {
                    throw new CommandException(ErrorCode.ERR_INVALID_ARGUMENT,
                            "Giá trị số vượt quá giới hạn cho phép: " + token);
                }
                values.push(number);
            }
        }

        if (values.size() != 1) {
            throw new CommandException(ErrorCode.ERR_SYNTAX, "Cú pháp biểu thức không hợp lệ");
        }
        return values.pop();
    }

    /**
     * Phân tích từ vựng và chuyển đổi biểu thức trung tố sang hàng đợi hậu tố (RPN) bằng Shunting-yard.
     */
    private Queue<String> toPostfix(String expr) {
        Queue<String> output = new ArrayDeque<>();
        Deque<Character> operators = new ArrayDeque<>();
        boolean expectOperand = true;
        boolean allowUnary = true;
        int i = 0;
        int len = expr.length();

        while (i < len) {
            char ch = expr.charAt(i);
            if (Character.isWhitespace(ch)) {
                i++;
                continue;
            }

            if (isAsciiDigit(ch)) {
                if (!expectOperand) {
                    throw new CommandException(ErrorCode.ERR_SYNTAX, "Thiếu toán tử giữa các toán hạng");
                }
                int start = i;
                while (i < len && isAsciiDigit(expr.charAt(i))) {
                    i++;
                }
                if (i < len && expr.charAt(i) == '.') {
                    i++;
                    if (i >= len || !isAsciiDigit(expr.charAt(i))) {
                        throw new CommandException(ErrorCode.ERR_SYNTAX, "Định dạng số thập phân không hợp lệ");
                    }
                    while (i < len && isAsciiDigit(expr.charAt(i))) {
                        i++;
                    }
                }
                if (i < len && (expr.charAt(i) == 'e' || expr.charAt(i) == 'E')) {
                    i++;
                    if (i < len && (expr.charAt(i) == '+' || expr.charAt(i) == '-')) {
                        i++;
                    }
                    if (i >= len || !isAsciiDigit(expr.charAt(i))) {
                        throw new CommandException(ErrorCode.ERR_SYNTAX, "Ký pháp khoa học không hợp lệ");
                    }
                    while (i < len && isAsciiDigit(expr.charAt(i))) {
                        i++;
                    }
                }
                if (i < len) {
                    char next = expr.charAt(i);
                    if (next == '.' || next == 'e' || next == 'E' || Character.isLetter(next)) {
                        throw new CommandException(ErrorCode.ERR_SYNTAX, "Định dạng số không hợp lệ");
                    }
                }
                output.offer(expr.substring(start, i));
                expectOperand = false;
                allowUnary = false;
            } else if (ch == '(') {
                if (!expectOperand) {
                    throw new CommandException(ErrorCode.ERR_SYNTAX, "Thiếu toán tử trước dấu ngoặc mở '('");
                }
                operators.push(ch);
                expectOperand = true;
                allowUnary = true;
                i++;
            } else if (ch == ')') {
                if (expectOperand) {
                    throw new CommandException(ErrorCode.ERR_SYNTAX,
                            "Dấu ngoặc đóng ')' không hợp lệ hoặc thiếu toán hạng");
                }
                boolean foundOpen = false;
                while (!operators.isEmpty()) {
                    char top = operators.pop();
                    if (top == '(') {
                        foundOpen = true;
                        break;
                    }
                    output.offer(String.valueOf(top));
                }
                if (!foundOpen) {
                    throw new CommandException(ErrorCode.ERR_SYNTAX, "Dấu ngoặc đóng ')' dư thừa");
                }
                expectOperand = false;
                allowUnary = false;
                i++;
            } else if (isOperator(ch)) {
                if (expectOperand) {
                    if (allowUnary && (ch == '+' || ch == '-')) {
                        // Biểu diễn dấu + / - một ngôi tại đầu biểu thức hoặc ngay sau '(' thành 0 +/- ...
                        output.offer("0");
                        operators.push(ch);
                        expectOperand = true;
                        allowUnary = false;
                        i++;
                    } else {
                        throw new CommandException(ErrorCode.ERR_SYNTAX,
                                "Toán tử '" + ch + "' đặt sai vị trí");
                    }
                } else {
                    int prec = precedence(ch);
                    while (!operators.isEmpty() && operators.peek() != '('
                            && precedence(operators.peek()) >= prec) {
                        output.offer(String.valueOf(operators.pop()));
                    }
                    operators.push(ch);
                    expectOperand = true;
                    allowUnary = false;
                    i++;
                }
            } else {
                throw new CommandException(ErrorCode.ERR_SYNTAX,
                        "Ký tự không hợp lệ trong biểu thức: '" + ch + "'");
            }
        }

        if (expectOperand) {
            throw new CommandException(ErrorCode.ERR_SYNTAX, "Biểu thức kết thúc thiếu toán hạng");
        }

        while (!operators.isEmpty()) {
            char top = operators.pop();
            if (top == '(') {
                throw new CommandException(ErrorCode.ERR_SYNTAX, "Thiếu dấu ngoặc đóng ')'");
            }
            output.offer(String.valueOf(top));
        }

        return output;
    }

    private static boolean isAsciiDigit(char ch) {
        return ch >= '0' && ch <= '9';
    }

    private static boolean isOperator(char ch) {
        return ch == '+' || ch == '-' || ch == '*' || ch == '/';
    }

    private static int precedence(char op) {
        return switch (op) {
            case '+', '-' -> 1;
            case '*', '/' -> 2;
            default -> 0;
        };
    }

    private static String formatResult(double value) {
        if (value == 0.0) {
            return "0";
        }
        // Kiểm tra chính xác miền long [-2^63, 2^63) để tránh ép kiểu sai 2^63 thành Long.MAX_VALUE
        if (Math.rint(value) == value && value >= MIN_EXACT_LONG && value < UPPER_BOUND_LONG) {
            return Long.toString((long) value);
        }
        return Double.toString(value);
    }
}

