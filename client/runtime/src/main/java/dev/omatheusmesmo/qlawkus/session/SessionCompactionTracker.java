package dev.omatheusmesmo.qlawkus.session;

import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkiverse.langchain4j.compaction.TokenBudget;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps compaction counts and the last window size per session in memory only, with no message text, for
 * {@code /context} and the once-per-turn compaction notice.
 */
@ApplicationScoped
public class SessionCompactionTracker {

    public record SessionSnapshot(
            int compactionCount, Instant lastCompactionAt, int tokensInWindow, int windowLimit) {
    }

    private static final class TurnAccumulator {
        int compactions;
        long tokensSaved;
    }

    private final ConcurrentHashMap<String, SessionSnapshot> bySession = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TurnAccumulator> activeTurns = new ConcurrentHashMap<>();

    public void beginTurn(String memoryId) {
        activeTurns.put(memoryId, new TurnAccumulator());
    }

    void onCompaction(CompactionReport report) {
        if (report == null || report.memoryId() == null) {
            return;
        }
        String memoryId = String.valueOf(report.memoryId());
        int limit = report.budget() == null ? 0 : report.budget().contextWindow();
        int used = Math.max(0, report.tokensAfter());
        SessionSnapshot previous = bySession.get(memoryId);
        int count = previous == null ? 1 : previous.compactionCount() + 1;
        bySession.put(memoryId, new SessionSnapshot(count, report.timestamp(), used, limit));

        TurnAccumulator turn = activeTurns.get(memoryId);
        if (turn != null) {
            turn.compactions++;
            turn.tokensSaved += Math.max(0, report.tokensSaved());
        }
    }

    public Optional<SessionSnapshot> snapshot(String memoryId) {
        return Optional.ofNullable(bySession.get(memoryId));
    }

    /** Drops a turn accumulator when the agent turn failed before {@link #endTurnNotice} ran. */
    public void ensureTurnEnded(String memoryId) {
        activeTurns.remove(memoryId);
    }

    public Optional<String> endTurnNotice(String memoryId) {
        TurnAccumulator turn = activeTurns.remove(memoryId);
        if (turn == null || turn.compactions == 0) {
            return Optional.empty();
        }
        return Optional.of("Compacted this session " + turn.compactions + " times this turn, about "
                + turn.tokensSaved + " tokens saved.");
    }

    /** Test hook: records a snapshot without going through compaction events. */
    public void recordSnapshot(String memoryId, SessionSnapshot snapshot) {
        bySession.put(memoryId, snapshot);
    }
}
