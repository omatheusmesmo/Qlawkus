package dev.omatheusmesmo.qlawkus.store.pg;

import javax.sql.DataSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

/** Counters are state and not knowledge to keep in git, so {@code hybrid} keeps them in PostgreSQL alone. */
@ApplicationScoped
@Typed(HybridUsageLog.class)
public class HybridUsageLog extends PgUsageLog {

    protected HybridUsageLog() {
    }

    @Inject
    public HybridUsageLog(Instance<DataSource> dataSources) {
        super(dataSources);
    }
}
