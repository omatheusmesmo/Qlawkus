package dev.omatheusmesmo.qlawkus.store.pg;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.session.SessionRetention;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler;

/**
 * Working-memory store for {@code qlawkus.cognition.backend=hybrid}. The rolling chat log is
 * high-churn, transient state, not git-versionable knowledge, so hybrid keeps it in Postgres just
 * like pgvector mode does. A full purge also clears snapshots left by reconciliation.
 */
@ApplicationScoped
@Typed(HybridWorkingMemoryStore.class)
public class HybridWorkingMemoryStore extends PgWorkingMemoryStore {

    private final CognitionReconciler reconciler;

    @Inject
    public HybridWorkingMemoryStore(PgWriteProbe writeProbe, Event<MessagesAppendedEvent> messagesAppended,
            Instance<SessionRetention> sessionRetention, CognitionReconciler reconciler) {
        super(writeProbe, messagesAppended, sessionRetention);
        this.reconciler = reconciler;
    }

    @Override
    public void purgeAll() {
        reconciler.purgeWorkingMemory();
    }
}
