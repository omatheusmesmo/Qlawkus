package dev.omatheusmesmo.qlawkus.task;

import java.time.Instant;
import java.util.Map;

public record ScheduledTask(
        String id,
        String memoryId,
        TaskDestination destination,
        String task,
        String cron,
        boolean oneShot,
        Instant createdAt,
        TaskStatus status,
        String crewTemplate,
        Map<String, String> crewValues,
        TaskRuns runs) {

    public ScheduledTask {
        crewValues = crewValues == null || crewValues.isEmpty() ? Map.of() : Map.copyOf(crewValues);
        runs = runs == null ? TaskRuns.NONE : runs;
    }

    public ScheduledTask(
            String id,
            String memoryId,
            TaskDestination destination,
            String task,
            String cron,
            boolean oneShot,
            Instant createdAt,
            TaskStatus status,
            String crewTemplate,
            Map<String, String> crewValues) {
        this(id, memoryId, destination, task, cron, oneShot, createdAt, status, crewTemplate, crewValues, TaskRuns.NONE);
    }

    public ScheduledTask(
            String id,
            String memoryId,
            TaskDestination destination,
            String task,
            String cron,
            boolean oneShot,
            Instant createdAt,
            TaskStatus status) {
        this(id, memoryId, destination, task, cron, oneShot, createdAt, status, null, Map.of());
    }

    public ScheduledTask withStatus(TaskStatus next) {
        return new ScheduledTask(id, memoryId, destination, task, cron, oneShot, createdAt, next,
                crewTemplate, crewValues, runs);
    }

    public ScheduledTask withRuns(TaskRuns next) {
        return new ScheduledTask(id, memoryId, destination, task, cron, oneShot, createdAt, status,
                crewTemplate, crewValues, next);
    }

    /** A one-time task whose run started and has not ended. */
    public boolean running() {
        return oneShot && status == TaskStatus.ACTIVE && runs.started() > 0;
    }

    /** A one-time task whose run a restart cut, so it may have partly run. */
    public boolean interrupted() {
        return oneShot && status == TaskStatus.MISSED && runs.started() > 0;
    }

    public boolean isCrewTemplate() {
        return crewTemplate != null && !crewTemplate.isBlank();
    }

    public String displayLabel() {
        return isCrewTemplate() ? "crew: " + crewTemplate : task;
    }
}
