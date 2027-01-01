package dev.omatheusmesmo.qlawkus.waiting;

import java.time.Instant;
import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One thing waiting for the owner, as a source reports it. The summary is card or list text, never
 * raw arguments.
 */
@RegisterForReflection
public record WaitingItem(WaitingKind kind, String id, Instant since, String summary, String href,
        List<WaitingAction> actions, boolean dismissible) {

    public WaitingItem {
        actions = actions == null ? List.of() : List.copyOf(actions);
    }
}
