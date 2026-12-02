package dev.omatheusmesmo.qlawkus.activity;

import java.util.Locale;

/**
 * Filter and limit parameters for querying {@link ActivityLog}.
 */
public record ActivityQuery(ActivityKind kind, String outcome, int limit) {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 500;

    public ActivityQuery {
        if (outcome != null) {
            String trimmed = outcome.strip();
            outcome = trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
        }
        limit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
    }

    /** Returns an unfiltered query capped at {@code limit}. */
    public static ActivityQuery all(int limit) {
        return new ActivityQuery(null, null, limit);
    }
}
