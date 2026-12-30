package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.markdown.ScheduledTaskJson;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskRestoreReport;
import tools.jackson.databind.node.ObjectNode;

/**
 * Saves the tasks and then has the scheduler load them the way it does after a restart. An id without the prefix of tasks
 * is refused, because it could be the one of a job of the agent itself.
 */
@ApplicationScoped
class TasksImport implements ImportPart {

    private static final String SUFFIX = ".json";
    private static final List<String> CREATED_AT = List.of("createdAt");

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
    public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
        Map<String, ScheduledTask> known = tasks.loadAll().stream()
                .collect(Collectors.toMap(ScheduledTask::id, task -> task, (one, other) -> one, LinkedHashMap::new));
        List<ImportItem> items = new ArrayList<>();
        if (mode == ImportMode.REPLACE) {
            known.keySet().stream().filter(id -> !entries.names().contains(id + SUFFIX))
                    .forEach(id -> items.add(ImportItem.remove(id, () -> cancel(id))));
        }
        for (String file : entries.names()) {
            String id = file.endsWith(SUFFIX) ? file.substring(0, file.length() - SUFFIX.length()) : file;
            if (mode == ImportMode.ADD && known.containsKey(id)) {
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
            if (!id.equals(task.id()) || task.status() == null || task.task() == null || task.cron() == null) {
                items.add(ImportItem.skip(id, "it is not a whole task"));
            } else if (!known.containsKey(id)) {
                items.add(ImportItem.add(id, () -> tasks.save(task)));
            } else if (isSame(known.get(id), task)) {
                items.add(ImportItem.unchanged(id));
            } else {
                items.add(ImportItem.add(id, () -> {
                    cancel(id);
                    tasks.save(task);
                }));
            }
        }
        return items;
    }

    /** One the scheduler does not hold, because there were too many, is only a record. */
    private void cancel(String id) {
        if (!scheduler.cancel(id)) {
            tasks.delete(id);
        }
    }

    private static boolean isSame(ScheduledTask here, ScheduledTask archived) {
        ObjectNode one = ScheduledTaskJson.tree(here);
        ObjectNode other = ScheduledTaskJson.tree(archived);
        return one.without(CREATED_AT).equals(other.without(CREATED_AT));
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
