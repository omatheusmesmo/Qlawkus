package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The part of a task ledger that outlives a reset and a restart: the objects created through the GitHub broker,
 * the last verification run and the latest checkpoint. It is kept on the session it belongs to, and it is written
 * only by {@link TaskLedgers} from observed tool results, never from model text.
 *
 * @param created the URLs of the pull requests and issues the broker saw created, oldest first
 * @param lastVerification the last verification run, or {@code null}
 * @param checkpoint the latest checkpoint, or {@code null}
 * @param updatedAt when this state was written; a merged state carries the later of the two copies' times
 */
public record DurableTaskState(
        List<String> created,
        TaskLedger.Verification lastVerification,
        TaskCheckpoint checkpoint,
        Instant updatedAt) {

    public static final int MAX_CREATED = 64;

    public DurableTaskState {
        created = created == null ? List.of() : List.copyOf(created);
    }

    /**
     * This copy merged with the copy a store already holds. Created items of both are kept, oldest first, without
     * duplicates and bounded by {@link #MAX_CREATED}, so two JVMs recording different items lose neither. The
     * verification and the checkpoint come from the newer copy, and the merged state carries the later update time.
     */
    public DurableTaskState mergedWith(DurableTaskState stored) {
        if (stored == null) {
            return this;
        }
        Set<String> items = new LinkedHashSet<>(stored.created);
        items.addAll(created);
        List<String> all = new ArrayList<>(items);
        List<String> bounded = all.subList(Math.max(0, all.size() - MAX_CREATED), all.size());
        boolean incomingIsNewer = !updatedAt.isBefore(stored.updatedAt);
        return new DurableTaskState(bounded,
                incomingIsNewer ? lastVerification : stored.lastVerification,
                incomingIsNewer ? checkpoint : stored.checkpoint,
                updatedAt.isAfter(stored.updatedAt) ? updatedAt : stored.updatedAt);
    }
}
