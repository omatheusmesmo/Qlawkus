package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.session.SessionIds;
import dev.omatheusmesmo.qlawkus.store.DurableTaskStateStore;

@ApplicationScoped
@Typed(PgDurableTaskStateStore.class)
public class PgDurableTaskStateStore implements DurableTaskStateStore {

    private final DurableTaskStateRepository repository;
    private final PgWriteProbe writeProbe;

    @Inject
    public PgDurableTaskStateStore(DurableTaskStateRepository repository, PgWriteProbe writeProbe) {
        this.repository = repository;
        this.writeProbe = writeProbe;
    }

    @Override
    public Optional<DurableTaskState> find(String sessionId) {
        if (!SessionIds.isStorable(sessionId)) {
            return Optional.empty();
        }
        return repository.find(sessionId);
    }

    @Override
    public void save(String sessionId, DurableTaskState state) {
        if (!SessionIds.isStorable(sessionId)) {
            throw new IllegalArgumentException("not a storable session id");
        }
        repository.save(sessionId, state);
    }

    @Override
    public void forget(String sessionId) {
        if (SessionIds.isStorable(sessionId)) {
            repository.delete(sessionId);
        }
    }

    @Override
    public void verifyWritable() {
        writeProbe.verify(PgWriteProbe.Table.SESSION_TASK_STATE);
    }
}
