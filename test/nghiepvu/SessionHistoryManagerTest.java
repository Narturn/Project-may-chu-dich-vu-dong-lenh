package nghiepvu;

import giaothuc.Request;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SessionHistoryManagerTest {
    @Test
    void emptySessionReturnsAnEmptyList() {
        SessionHistoryManager history = new SessionHistoryManager(2);

        assertTrue(history.getRecentCommands().isEmpty());
        assertEquals("[]", history.formatHistory());
    }

    @Test
    void keepsTheNewestEntriesInOrderWithTimestampsAndArguments() {
        SessionHistoryManager history = new SessionHistoryManager(2);
        LocalDateTime time = LocalDateTime.of(2026, 12, 2, 10, 30);
        Request echo = new Request("ECHO", "Xin  chào", time.plusSeconds(1));
        Request date = new Request("DATE", "", time.plusSeconds(2));

        history.recordCommand(new Request("TIME", "", time));
        history.recordCommand(echo);
        history.recordCommand(date);

        assertEquals(List.of(echo, date), history.getRecentCommands());
        assertEquals("[2026-12-02 10:30:01 ECHO Xin  chào\n2026-12-02 10:30:02 DATE]",
                history.formatHistory());
    }

    @Test
    void recentCommandsIsAnImmutableSnapshot() {
        SessionHistoryManager history = new SessionHistoryManager(1);
        Request first = Request.of("TIME", "");
        history.recordCommand(first);
        List<Request> snapshot = history.getRecentCommands();

        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        history.recordCommand(Request.of("DATE", ""));

        assertEquals(List.of(first), snapshot);
    }

    @Test
    void rejectsNonPositiveCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new SessionHistoryManager(0));
        assertThrows(IllegalArgumentException.class, () -> new SessionHistoryManager(-1));
    }
}
