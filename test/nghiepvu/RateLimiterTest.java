package nghiepvu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class RateLimiterTest {
    @Test
    void releasesEachSlotAtTheSlidingWindowBoundary() {
        AtomicLong now = new AtomicLong();
        RateLimiter limiter = new RateLimiter(2, 1000, now::get);

        assertTrue(limiter.tryAcquire("client"));
        now.set(TimeUnit.MILLISECONDS.toNanos(400));
        assertTrue(limiter.tryAcquire("client"));

        now.set(TimeUnit.MILLISECONDS.toNanos(999));
        assertFalse(limiter.tryAcquire("client"));
        now.set(TimeUnit.MILLISECONDS.toNanos(1000));
        assertTrue(limiter.tryAcquire("client"));

        now.set(TimeUnit.MILLISECONDS.toNanos(1399));
        assertFalse(limiter.tryAcquire("client"));
        now.set(TimeUnit.MILLISECONDS.toNanos(1400));
        assertTrue(limiter.tryAcquire("client"));
    }

    @Test
    void keepsQuotasSeparateAndClearsOnlyTheEvictedClient() {
        RateLimiter limiter = new RateLimiter(1, 1000, () -> 0L);

        assertTrue(limiter.tryAcquire("first"));
        assertFalse(limiter.tryAcquire("first"));
        assertTrue(limiter.tryAcquire("second"));

        limiter.evictClient("first");

        assertTrue(limiter.tryAcquire("first"));
        assertFalse(limiter.tryAcquire("second"));
    }

    @Test
    @Timeout(5)
    void checksAndRecordsRequestsAtomicallyForTheSameClient() throws Exception {
        RateLimiter limiter = new RateLimiter(3, 1000, () -> 0L);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();

        try (ExecutorService workers = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                results.add(workers.submit(() -> {
                    start.await();
                    return limiter.tryAcquire("client");
                }));
            }
            start.countDown();

            int accepted = 0;
            for (Future<Boolean> result : results) {
                if (result.get(2, TimeUnit.SECONDS)) {
                    accepted++;
                }
            }
            assertEquals(3, accepted);
        }
    }

    @Test
    void rejectsInvalidLimitsAndClientKeys() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(0, 1000));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(3, 0));
        RateLimiter limiter = new RateLimiter(3, 1000);
        assertThrows(IllegalArgumentException.class, () -> limiter.tryAcquire(null));
        assertThrows(IllegalArgumentException.class, () -> limiter.tryAcquire(" "));
    }
}
