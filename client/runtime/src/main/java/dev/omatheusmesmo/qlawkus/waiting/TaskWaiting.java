package dev.omatheusmesmo.qlawkus.waiting;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import dev.omatheusmesmo.qlawkus.task.TaskView;

/** Paused recurring tasks and one-time tasks a restart or a pause missed. */
@ApplicationScoped
public class TaskWaiting implements WaitingSource {

    private final Supplier<List<TaskView>> tasks;

    @Inject
    public TaskWaiting(DynamicTaskScheduler scheduler) {
        this(scheduler::list);
    }

    TaskWaiting(Supplier<List<TaskView>> tasks) {
        this.tasks = tasks;
    }

    @Override
    public List<WaitingItem> waiting() {
        List<WaitingItem> items = new ArrayList<>();
        for (TaskView view : tasks.get()) {
            ScheduledTask task = view.task();
            if (task.status() == TaskStatus.PAUSED) {
                items.add(paused(task));
            } else if (task.status() == TaskStatus.MISSED) {
                items.add(missed(task));
            }
        }
        return items;
    }

    private static WaitingItem paused(ScheduledTask task) {
        return new WaitingItem(WaitingKind.TASK_PAUSED, task.id(), task.createdAt(), task.displayLabel(),
                "/console/schedule",
                List.of(new WaitingAction("resume", "POST", "/api/admin/scheduled-tasks/" + task.id() + "/resume"),
                        new WaitingAction("cancel", "DELETE", "/api/admin/scheduled-tasks/" + task.id())),
                false);
    }

    private static WaitingItem missed(ScheduledTask task) {
        return new WaitingItem(WaitingKind.INTERRUPTED, task.id(), task.createdAt(), task.displayLabel(),
                "/console/schedule",
                List.of(new WaitingAction("cancel", "DELETE", "/api/admin/scheduled-tasks/" + task.id())), false);
    }
}
