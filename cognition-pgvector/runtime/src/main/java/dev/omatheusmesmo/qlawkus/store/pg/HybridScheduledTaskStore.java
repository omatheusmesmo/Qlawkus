package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.file.Path;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;

/**
 * Hybrid {@link ScheduledTaskStore}, active when {@code qlawkus.cognition.backend=hybrid}. Each task is
 * written to its file (the source of truth, editable and versionable) and mirrored into the
 * {@code scheduled_task} table; reads come from the files. Chosen at boot by {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(HybridScheduledTaskStore.class)
public class HybridScheduledTaskStore implements ScheduledTaskStore {

    private final MarkdownScheduledTaskStore files;
    private final ScheduledTaskRepository tasks;
    private final PgWriteProbe writeProbe;

    @Inject
    public HybridScheduledTaskStore(AgentConfig config, ScheduledTaskRepository tasks, PgWriteProbe writeProbe) {
        this(Path.of(config.state().root(), MarkdownScheduledTaskStore.DIRECTORY_NAME), tasks, writeProbe);
    }

    HybridScheduledTaskStore(Path directory, ScheduledTaskRepository tasks, PgWriteProbe writeProbe) {
        this.files = new MarkdownScheduledTaskStore(directory);
        this.tasks = tasks;
        this.writeProbe = writeProbe;
    }

    @Override
    public void save(ScheduledTask task) {
        files.save(task);
        tasks.save(task);
    }

    @Override
    public void delete(String id) {
        files.delete(id);
        tasks.delete(id);
    }

    @Override
    public List<ScheduledTask> loadAll() {
        return files.loadAll();
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
        writeProbe.verify(PgWriteProbe.Table.SCHEDULED_TASK);
    }
}
