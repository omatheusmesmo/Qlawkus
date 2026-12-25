package dev.omatheusmesmo.qlawkus.activity;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import io.quarkus.logging.Log;

/**
 * Best-effort activity recording helper shared by background producers so an activity-store failure
 * never aborts or blocks the background run itself.
 */
public final class ActivityRecorder {

    private ActivityRecorder() {
    }

    /** Records {@code entry} when {@code log} is present, logging a warning on failure. */
    public static void recordSafely(ActivityLog log, ActivityEntry entry) {
        if (log == null || entry == null) {
            return;
        }
        try {
            log.record(entry);
        } catch (RuntimeException failure) {
            Log.warnf("Could not record activity %s (%s)", entry.name(), failure.getClass().getSimpleName());
        }
    }

    /** Records a scheduled background job execution measured from {@code startedNanos}. */
    public static void recordJob(ActivityLog log, String name, String outcome, long startedNanos) {
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        recordSafely(log, new ActivityEntry(Instant.now(), ActivityKind.JOB, name, outcome, durationMs, null, null));
    }
}
