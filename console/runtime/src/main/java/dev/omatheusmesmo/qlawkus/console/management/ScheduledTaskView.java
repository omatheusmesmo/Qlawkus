package dev.omatheusmesmo.qlawkus.console.management;

import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import dev.omatheusmesmo.qlawkus.task.TaskView;
import io.quarkus.qute.TemplateData;

@TemplateData
public record ScheduledTaskView(String id, String description, String cron, String provider, String chat,
        boolean oneShot, TaskStatus status, boolean interrupted, TimeLabel nextFireTime) {
    static ScheduledTaskView of(TaskView view, TimeLabel nextFireTime) {
        var task = view.task();
        return new ScheduledTaskView(task.id(), task.displayLabel(), task.cron(), task.destination().providerId(),
                task.destination().chatId(), task.oneShot(), task.status(), task.interrupted(), nextFireTime);
    }

    public String statusLabel() {
        return switch (status) {
            case ACTIVE -> "Active";
            case MISSED -> interrupted ? "Interrupted" : "Missed";
            case INVALID -> "Invalid";
            case PAUSED -> "Paused";
        };
    }

    public boolean paused() {
        return status == TaskStatus.PAUSED;
    }

    public boolean active() {
        return status == TaskStatus.ACTIVE;
    }

    public boolean runnable() {
        return status == TaskStatus.ACTIVE || status == TaskStatus.PAUSED;
    }
}
