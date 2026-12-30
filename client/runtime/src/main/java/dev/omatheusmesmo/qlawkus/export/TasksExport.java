package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.markdown.ScheduledTaskJson;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;

@ApplicationScoped
class TasksExport implements ExportPart {

    private final ScheduledTaskStore tasks;

    @Inject
    TasksExport(ScheduledTaskStore tasks) {
        this.tasks = tasks;
    }

    @Override
    public String name() {
        return "tasks";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        for (ScheduledTask task : tasks.loadAll()) {
            sink.json(task.id() + ".json", ScheduledTaskJson.tree(task));
        }
    }
}
