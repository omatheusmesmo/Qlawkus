package dev.omatheusmesmo.qlawkus.agent;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * How many messages wait, by origin and by reason, and when the next one can go. It has no text and no chat.
 *
 * @param nextRelease when the next message can go, or null when none waits
 */
public record HeldMessagesStatus(int held, Map<String, Long> origins, Map<String, Long> reasons, Instant nextRelease) {

    public static final HeldMessagesStatus NONE = new HeldMessagesStatus(0, Map.of(), Map.of(), null);

    /** The origins in one line, such as {@code heartbeat 1, routine 2}. */
    public String originsText() {
        return origins.entrySet().stream().map(entry -> entry.getKey() + " " + entry.getValue())
                .collect(Collectors.joining(", "));
    }
}
