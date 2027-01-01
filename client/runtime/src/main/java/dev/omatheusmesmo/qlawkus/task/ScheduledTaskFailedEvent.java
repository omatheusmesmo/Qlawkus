package dev.omatheusmesmo.qlawkus.task;

import java.util.UUID;

/**
 * Requests a best-effort failure notice at the scheduled task's authorized destination. {@code pausedAfter} is how many
 * failures in a row paused the task, or 0 when it goes on.
 */
public record ScheduledTaskFailedEvent(String taskId, UUID runId, TaskDestination destination, String errorType,
        int pausedAfter) {

    private static final String INTERRUPTED = "Interrupted";

    /** The notice for a one-time task that was running when the agent stopped. The id of that run died with it. */
    static ScheduledTaskFailedEvent interrupted(String taskId, TaskDestination destination) {
        return new ScheduledTaskFailedEvent(taskId, UUID.randomUUID(), destination, INTERRUPTED, 0);
    }

    public boolean interrupted() {
        return INTERRUPTED.equals(errorType);
    }
}
