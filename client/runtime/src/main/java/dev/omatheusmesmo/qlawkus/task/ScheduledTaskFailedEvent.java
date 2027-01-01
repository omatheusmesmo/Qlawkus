package dev.omatheusmesmo.qlawkus.task;

import java.util.UUID;

/**
 * Requests a best-effort failure notice at the scheduled task's authorized destination. {@code pausedAfter} is how many
 * failures in a row paused the task, or 0 when it goes on.
 */
public record ScheduledTaskFailedEvent(String taskId, UUID runId, TaskDestination destination, String errorType,
        int pausedAfter) {
}
