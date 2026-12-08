package dev.omatheusmesmo.qlawkus.heartbeat;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import dev.omatheusmesmo.qlawkus.task.TaskView;

@ApplicationScoped
class HeartbeatObservationSource {

    private final DynamicTaskScheduler scheduler;
    private final FactStore facts;

    @Inject
    HeartbeatObservationSource(DynamicTaskScheduler scheduler, FactStore facts) {
        this.scheduler = scheduler;
        this.facts = facts;
    }

    HeartbeatObservations read() {
        var tasks = scheduler.list().stream().map(TaskView::task).toList();
        long problems = tasks.stream()
                .filter(task -> task.status() == TaskStatus.MISSED || task.status() == TaskStatus.INVALID).count();
        return new HeartbeatObservations(tasks.size(), (int) problems, !facts.listFactTexts(1).isEmpty());
    }
}
