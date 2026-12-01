package nghiepvu;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** F15 giới hạn số yêu cầu mỗi client trong một cửa sổ thời gian trượt. */
public class RateLimiter {
    private final int maxRequests;
    private final long windowNanos;
    private final LongSupplier nanoTime;
    private final Map<String, Deque<Long>> requestTimesByClient = new HashMap<>();

    public RateLimiter(int maxRequests, long windowMillis) {
        this(maxRequests, windowMillis, System::nanoTime);
    }

    // Nguồn thời gian đơn điệu giúp đo khoảng thời gian và kiểm thử mốc hết hạn.
    RateLimiter(int maxRequests, long windowMillis, LongSupplier nanoTime) {
        if (maxRequests <= 0 || windowMillis <= 0) {
            throw new IllegalArgumentException("Số lượt và thời gian của cửa sổ phải lớn hơn 0");
        }
        this.maxRequests = maxRequests;
        this.windowNanos = TimeUnit.MILLISECONDS.toNanos(windowMillis);
        this.nanoTime = Objects.requireNonNull(nanoTime);
    }

    /** Dọn các mốc đã hết hạn rồi kiểm tra và ghi lượt mới trong cùng một khóa. */
    public synchronized boolean tryAcquire(String clientKey) {
        if (clientKey == null || clientKey.isBlank()) {
            throw new IllegalArgumentException("ID kết nối không được rỗng");
        }

        long now = nanoTime.getAsLong();
        Deque<Long> requestTimes = requestTimesByClient.computeIfAbsent(clientKey, key -> new ArrayDeque<>());
        while (!requestTimes.isEmpty() && now - requestTimes.getFirst() >= windowNanos) {
            requestTimes.removeFirst();
        }
        if (requestTimes.size() >= maxRequests) {
            return false;
        }

        requestTimes.addLast(now);
        return true;
    }

    /** Giải phóng cửa sổ của một kết nối sau khi kết thúc phiên. */
    public synchronized void evictClient(String clientKey) {
        requestTimesByClient.remove(clientKey);
    }
}
