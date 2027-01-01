package dev.omatheusmesmo.qlawkus.autonomy;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Where the pause stands. {@code skipped} counts what did not start since the pause began or since the last restart,
 * whichever is later. {@code unreadable} means that the agent paused itself, because the saved state could not be
 * read, and not that the owner did.
 */
@RegisterForReflection
public record AutonomyStatus(boolean paused, Instant since, boolean unreadable, Map<String, Long> skipped) {

    /** What did not start, such as {@code heartbeat 12, scheduled-task 3}, or an empty text. */
    public String skippedText() {
        return skipped.entrySet().stream().map(count -> count.getKey() + " " + count.getValue())
                .collect(Collectors.joining(", "));
    }
}
