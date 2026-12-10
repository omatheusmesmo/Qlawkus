package dev.omatheusmesmo.qlawkus.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkiverse.langchain4j.compaction.TokenBudget;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CompactionNoticeTest {

    @Test
    void compactionCountsTowardNoticeWhenBeginTurnWasSkipped() {
        SessionCompactionTracker tracker = new SessionCompactionTracker();
        tracker.onCompaction(new CompactionReport("task-1", "owner", "pipeline", Instant.now(), 10, 8, 30_000,
                20_000, TokenBudget.of(32_000), Duration.ofMillis(5), List.of(), false, false));

        String line = tracker.endTurnNotice("task-1").orElseThrow();
        assertTrue(line.startsWith("Compacted this session 1 times this turn,"), line);
    }

    @Test
    void threeCompactionsInOneTurnProduceOneLine() {
        SessionCompactionTracker tracker = new SessionCompactionTracker();
        tracker.beginTurn("task-1");

        for (int step = 0; step < 3; step++) {
            tracker.onCompaction(new CompactionReport("task-1", "owner", "pipeline", Instant.now(), 10, 8, 30_000,
                    20_000 - step * 1_000, TokenBudget.of(32_000), Duration.ofMillis(5), List.of(), false, false));
        }

        String line = tracker.endTurnNotice("task-1").orElseThrow();
        assertTrue(line.startsWith("Compacted this session 3 times this turn,"), line);
        assertTrue(line.contains("tokens saved."), line);
    }
}
