package dev.omatheusmesmo.qlawkus.activity;

import java.util.List;

/**
 * Persistence SPI for the agent's background activity timeline. Implementations store identifiers,
 * outcomes, durations, and destinations only, and keep history bounded by the configured
 * retention window.
 */
public interface ActivityLog {

    /** No-op fallback for unit tests that construct producers directly without CDI. */
    ActivityLog NOOP = new ActivityLog() {
        @Override
        public void record(ActivityEntry entry) {
        }

        @Override
        public List<ActivityEntry> recent(ActivityQuery query) {
            return List.of();
        }
    };

    /** Records one completed background run. */
    void record(ActivityEntry entry);

    /** Returns matching entries, newest first, up to {@link ActivityQuery#limit()}. */
    List<ActivityEntry> recent(ActivityQuery query);

    /** Proves the backing store can be written without leaving probe state behind. */
    default void verifyWritable() {
    }
}
