package dev.omatheusmesmo.qlawkus.store.pg;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler;

/**
 * Working-memory store for {@code qlawkus.cognition.backend=hybrid}. The rolling chat log is
 * high-churn, transient state, not git-versionable knowledge, so hybrid keeps it in Postgres just
 * like pgvector mode does. A full purge also clears snapshots left by reconciliation.
 */
@ApplicationScoped
@Typed(HybridWorkingMemoryStore.class)
public class HybridWorkingMemoryStore extends PgWorkingMemoryStore {

    @Inject
    CognitionReconciler reconciler;

    @Override
    public void purgeAll() {
        reconciler.purgeWorkingMemory();
    }
}
