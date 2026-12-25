package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.file.Path;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.SessionIds;
import dev.omatheusmesmo.qlawkus.store.DurableTaskStateStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownDurableTaskStateStore;

@ApplicationScoped
@Typed(HybridDurableTaskStateStore.class)
public class HybridDurableTaskStateStore implements DurableTaskStateStore {

    private final MarkdownDurableTaskStateStore files;
    private final DurableTaskStateRepository repository;
    private final PgWriteProbe writeProbe;

    @Inject
    public HybridDurableTaskStateStore(AgentConfig config, DurableTaskStateRepository repository,
            PgWriteProbe writeProbe) {
        this(Path.of(config.state().root(), MarkdownDurableTaskStateStore.DIRECTORY_NAME), repository, writeProbe);
    }

    HybridDurableTaskStateStore(Path directory, DurableTaskStateRepository repository, PgWriteProbe writeProbe) {
        this.files = new MarkdownDurableTaskStateStore(directory);
        this.repository = repository;
        this.writeProbe = writeProbe;
    }

    /** The newer of the file copy and the database copy, so a switch of backend keeps what either side holds. */
    @Override
    public Optional<DurableTaskState> find(String sessionId) {
        if (!SessionIds.isStorable(sessionId)) {
            return Optional.empty();
        }
        Optional<DurableTaskState> file = files.find(sessionId);
        Optional<DurableTaskState> database = repository.find(sessionId);
        if (file.isEmpty()) {
            return database;
        }
        if (database.isEmpty()) {
            return file;
        }
        DurableTaskState newer = database.get().updatedAt().isAfter(file.get().updatedAt()) ? database.get() : file.get();
        DurableTaskState older = newer == database.get() ? file.get() : database.get();
        return Optional.of(newer.mergedWith(older));
    }

    @Override
    public void save(String sessionId, DurableTaskState state) {
        if (!SessionIds.isStorable(sessionId)) {
            throw new IllegalArgumentException("not a storable session id");
        }
        files.save(sessionId, state);
        repository.save(sessionId, state);
    }

    @Override
    public void forget(String sessionId) {
        if (!SessionIds.isStorable(sessionId)) {
            return;
        }
        files.forget(sessionId);
        repository.delete(sessionId);
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
        writeProbe.verify(PgWriteProbe.Table.SESSION_TASK_STATE);
    }
}
