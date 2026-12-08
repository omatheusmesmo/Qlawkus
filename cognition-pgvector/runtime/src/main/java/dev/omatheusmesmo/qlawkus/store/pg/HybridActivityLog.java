package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Clock;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityConfig;

/**
 * Activity log for {@code qlawkus.cognition.backend=hybrid}. Like working memory, the rolling
 * activity timeline is transient operational state rather than git-versionable knowledge, so hybrid
 * keeps it in Postgres by reusing {@link PgActivityLog}.
 */
@ApplicationScoped
@Typed(HybridActivityLog.class)
public class HybridActivityLog extends PgActivityLog {

    protected HybridActivityLog() {
        super();
    }

    @Inject
    public HybridActivityLog(ActivityLogRepository repository, PgWriteProbe writeProbe, ActivityConfig config) {
        super(repository, writeProbe, config);
    }

    HybridActivityLog(ActivityLogRepository repository, PgWriteProbe writeProbe, int retentionDays, Clock clock) {
        super(repository, writeProbe, retentionDays, clock);
    }
}
