package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.markdown.ScheduledTaskJson;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskRestoreReport;

/**
 * Saves the tasks and then has the scheduler load them the way it does after a restart. An id without the prefix of tasks
 * is refused, because it could be the one of a job of the agent itself.
 */
@ApplicationScoped
class TasksImport implements ImportPart {

    private static final String SUFFIX = ".json";

    private final ScheduledTaskStore tasks;
    private final DynamicTaskScheduler scheduler;

    @Inject
    TasksImport(ScheduledTaskStore tasks, DynamicTaskScheduler scheduler) {
        this.tasks = tasks;
        this.scheduler = scheduler;
    }

    @Override
    public String name() {
        return "tasks";
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries) throws IOException {
        Set<String> known = tasks.loadAll().stream().map(ScheduledTask::id).collect(Collectors.toSet());
        List<ImportItem> items = new ArrayList<>();
        for (String file : entries.names()) {
            String id = file.endsWith(SUFFIX) ? file.substring(0, file.length() - SUFFIX.length()) : file;
            if (known.contains(id)) {
                items.add(ImportItem.unchanged(id));
                continue;
            }
            if (!id.startsWith(DynamicTaskScheduler.ID_PREFIX)) {
                items.add(ImportItem.skip(id, "its id is not one of a task"));
                continue;
            }
            ScheduledTask task;
            try {
                task = ScheduledTaskJson.read(entries.json(file).orElseThrow());
            } catch (IllegalArgumentException | DateTimeException e) {
                items.add(ImportItem.skip(id, "it is not a task this release can read"));
                continue;
            }
            items.add(id.equals(task.id()) && task.status() != null && task.task() != null && task.cron() != null
                    ? ImportItem.add(id, () -> tasks.save(task))
                    : ImportItem.skip(id, "it is not a whole task"));
        }
        return items;
    }

    @Override
    public List<String> finish() {
        TaskRestoreReport report = scheduler.restore();
        List<String> notes = new ArrayList<>();
        note(notes, report.missed(), "tasks were due while no agent ran, and are listed as missed");
        note(notes, report.invalid(), "tasks have a schedule that cannot run here");
        note(notes, report.held(), "tasks are stored but not scheduled, because there are too many");
        return notes;
    }

    private static void note(List<String> notes, int count, String text) {
        if (count > 0) {
            notes.add(count + " " + text);
        }
    }
}
