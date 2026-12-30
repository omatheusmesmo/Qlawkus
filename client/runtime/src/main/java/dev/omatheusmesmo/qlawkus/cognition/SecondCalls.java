package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;

/**
 * Questions a tool answered a call with, so that the same call made again counts as the answer. Kept in memory for a short
 * time, and good for one call.
 */
class SecondCalls<K> {

    static final int MAX = 64;
    static final Duration MAX_AGE = Duration.ofMinutes(10);

    private final Clock clock;
    private final LinkedHashMap<K, Instant> asked = new LinkedHashMap<>();

    SecondCalls(Clock clock) {
        this.clock = clock;
    }

    /** Whether this was asked before and now is answered; otherwise it is asked from here on. */
    synchronized boolean isAnswerTo(K question) {
        Instant now = clock.instant();
        asked.values().removeIf(at -> at.plus(MAX_AGE).isBefore(now));
        if (asked.remove(question) != null) {
            return true;
        }
        if (asked.size() == MAX) {
            asked.pollFirstEntry();
        }
        asked.put(question, now);
        return false;
    }
}
