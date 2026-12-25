package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.store.markdown.DurableTaskStateJson;

/**
 * Panache access to the {@code session_task_state} table. A save takes the same transaction-scoped advisory lock per
 * session that {@link SessionRepository} takes, so two writers of one session are serialized even before a row
 * exists, and keeps the copy with the newer {@code updated_at}.
 */
@ApplicationScoped
public class DurableTaskStateRepository {

    @Transactional
    public void save(String sessionId, DurableTaskState incoming) {
        DurableTaskStateEntity.getEntityManager()
                .createNativeQuery("select pg_advisory_xact_lock(hashtext(?1))")
                .setParameter(1, sessionId)
                .getSingleResult();
        DurableTaskStateEntity entity = DurableTaskStateEntity.findById(sessionId, LockModeType.PESSIMISTIC_WRITE);
        if (entity == null) {
            entity = new DurableTaskStateEntity();
            entity.sessionId = sessionId;
            entity.body = DurableTaskStateJson.write(incoming);
            entity.updatedAt = incoming.updatedAt();
            entity.persist();
            return;
        }
        DurableTaskState merged = incoming.mergedWith(DurableTaskStateJson.read(entity.body));
        entity.body = DurableTaskStateJson.write(merged);
        entity.updatedAt = merged.updatedAt();
    }

    @Transactional
    public Optional<DurableTaskState> find(String sessionId) {
        DurableTaskStateEntity entity = DurableTaskStateEntity.findById(sessionId);
        return Optional.ofNullable(entity).map(found -> DurableTaskStateJson.read(found.body));
    }

    @Transactional
    public void delete(String sessionId) {
        DurableTaskStateEntity.deleteById(sessionId);
    }
}
