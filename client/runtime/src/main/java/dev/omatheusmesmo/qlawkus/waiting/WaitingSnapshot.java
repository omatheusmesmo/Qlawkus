package dev.omatheusmesmo.qlawkus.waiting;

import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Everything waiting for the owner. {@code total} is the real count; {@code items} holds at most 100,
 * newest first. {@code incomplete} names a source that could not be read.
 */
@RegisterForReflection
public record WaitingSnapshot(int total, List<String> incomplete, List<WaitingEntry> items) {

    public WaitingSnapshot {
        incomplete = incomplete == null ? List.of() : List.copyOf(incomplete);
        items = items == null ? List.of() : List.copyOf(items);
    }
}
