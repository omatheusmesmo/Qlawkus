package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.session.Session;

/**
 * Panache access to the {@code session} and {@code session_binding} tables, shared by the pg and hybrid session
 * stores. A save first takes a transaction-scoped advisory lock on the session id, so two callers racing to record
 * the same session are serialized even while no row exists yet (a row lock cannot cover an insert), then locks the
 * row and compares {@code updated_at}, so the newer copy wins; the bindings are replaced together with the session
 * in the same transaction.
 */
@ApplicationScoped
public class SessionRepository {

    /**
     * Records the session unless the stored copy is newer. A copy with the same {@code updatedAt} replaces the
     * stored one only when {@code replaceAtSameTime} is set, which a repair from another backend leaves off.
     */
    @Transactional
    public void save(Session session, boolean replaceAtSameTime) {
        SessionEntity.getEntityManager()
                .createNativeQuery("select pg_advisory_xact_lock(hashtext(?1))")
                .setParameter(1, session.id())
                .getSingleResult();
        SessionEntity entity = SessionEntity.findById(session.id(), LockModeType.PESSIMISTIC_WRITE);
        if (entity == null) {
            entity = new SessionEntity();
            entity.id = session.id();
            entity.copyFrom(session);
            entity.persist();
            return;
        }
        int order = entity.updatedAt.compareTo(session.updatedAt());
        if (order < 0 || (order == 0 && replaceAtSameTime)) {
            entity.copyFrom(session);
        }
    }

    @Transactional
    public Optional<Session> find(String id) {
        SessionEntity entity = SessionEntity.findById(id);
        return Optional.ofNullable(entity).map(SessionEntity::toSession);
    }

    @Transactional
    public List<Session> listAll() {
        return SessionEntity.<SessionEntity> list("order by lastActivityAt desc, id").stream()
                .map(SessionEntity::toSession)
                .toList();
    }

    @Transactional
    public void delete(String id) {
        SessionBindingEntity.delete("session.id", id);
        SessionEntity.deleteById(id);
    }
}
