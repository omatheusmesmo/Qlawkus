package dev.omatheusmesmo.qlawkus.task;

import java.time.Instant;
import java.util.UUID;

/** A task lifecycle transition carrying correlation IDs and delivery counts only. */
public record TaskAuditEvent(String taskId, UUID runId, String provider, Stage stage,
        Instant nextFire, String errorType, Integer httpStatus,
        Integer acceptedParts, Integer totalParts, boolean manual) {

    public TaskAuditEvent(String taskId, UUID runId, String provider, Stage stage,
            Instant nextFire, String errorType, Integer httpStatus,
            Integer acceptedParts, Integer totalParts) {
        this(taskId, runId, provider, stage, nextFire, errorType, httpStatus, acceptedParts, totalParts, false);
    }

    public enum Stage {
        SCHEDULED,
        RESTORED,
        MISSED,
        INVALID,
        CANCELLED,
        PAUSED,
        RESUMED,
        STARTED,
        NO_REPLY,
        QUEUED,
        KEPT,
        EXECUTION_FAILED,
        DELIVERY_HELD,
        DELIVERY_SENT,
        DELIVERY_PARTIAL,
        DELIVERY_FAILED,
        DELIVERY_NO_PROVIDER,
        FAILURE_NOTICE_SENT,
        FAILURE_NOTICE_FAILED
    }
}
