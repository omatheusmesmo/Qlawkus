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
        Map<String, String> crewValues
) {

    public ScheduledTask {
        crewValues = crewValues == null || crewValues.isEmpty() ? Map.of() : Map.copyOf(crewValues);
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
                crewTemplate, crewValues);
    }

    public boolean isCrewTemplate() {
        return crewTemplate != null && !crewTemplate.isBlank();
    }

    public String displayLabel() {
        return isCrewTemplate() ? "crew: " + crewTemplate : task;
    }
}
