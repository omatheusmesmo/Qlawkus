package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionIds;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;

@ApplicationScoped
@Typed(HybridSessionStore.class)
public class HybridSessionStore implements SessionStore {

    private final MarkdownSessionStore files;
    private final SessionRepository repository;
    private final PgWriteProbe writeProbe;

    @Inject
    public HybridSessionStore(AgentConfig config, SessionRepository repository, PgWriteProbe writeProbe) {
        this(Path.of(config.state().root(), MarkdownSessionStore.DIRECTORY_NAME), repository, writeProbe);
    }

    HybridSessionStore(Path directory, SessionRepository repository, PgWriteProbe writeProbe) {
        this.files = new MarkdownSessionStore(directory);
        this.repository = repository;
        this.writeProbe = writeProbe;
    }

    @Override
    public Optional<Session> findRecorded(String id) {
        if (!SessionIds.isStorable(id)) {
            return Optional.empty();
        }
        return SessionRecovery.loadOne(id, files, repository, true);
    }

    @Override
    public List<Session> list(SessionStatus... statuses) {
        return SessionRecovery.loadAll(files, repository, true, statuses);
    }

    @Override
    public void save(Session session) {
        if (!SessionIds.isStorable(session.id())) {
            throw new IllegalArgumentException("not a storable session id");
        }
        try {
            files.save(session);
        } catch (RuntimeException fileFailure) {
            try {
                repository.save(session, true);
            } catch (RuntimeException databaseFailure) {
                fileFailure.addSuppressed(databaseFailure);
            }
            throw fileFailure;
        }
        repository.save(session, true);
    }

    @Override
    public void forgetRecorded(String id) {
        if (!SessionIds.isStorable(id)) {
            return;
        }
        repository.delete(id);
        files.forgetRecorded(id);
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
        writeProbe.verify(PgWriteProbe.Table.SESSION);
        writeProbe.verify(PgWriteProbe.Table.SESSION_BINDING);
    }
}
