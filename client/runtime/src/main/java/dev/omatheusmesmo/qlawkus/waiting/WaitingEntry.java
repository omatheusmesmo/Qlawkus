package dev.omatheusmesmo.qlawkus.waiting;

import java.time.Instant;
import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** One waiting item as {@code GET /api/admin/waiting} returns it. */
@RegisterForReflection
public record WaitingEntry(WaitingKind kind, String id, String key, Instant since, long ageSeconds, String summary,
        String href, boolean dismissible, List<WaitingAction> actions) {

    public WaitingEntry {
        actions = actions == null ? List.of() : List.copyOf(actions);
    }
}
