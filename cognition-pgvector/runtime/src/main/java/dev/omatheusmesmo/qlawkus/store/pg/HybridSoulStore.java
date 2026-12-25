package dev.omatheusmesmo.qlawkus.store.pg;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

/**
 * Persona store for {@code qlawkus.cognition.backend=hybrid}: a straight reuse of
 * {@link PgSoulStore}, so hybrid keeps the singleton persona in Postgres like pgvector mode.
 */
@ApplicationScoped
@Typed(HybridSoulStore.class)
public class HybridSoulStore extends PgSoulStore {

    @Inject
    public HybridSoulStore(PgWriteProbe writeProbe) {
        super(writeProbe);
    }
}
