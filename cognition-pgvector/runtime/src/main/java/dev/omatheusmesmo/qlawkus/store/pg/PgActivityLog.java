package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityConfig;
import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.activity.MarkdownActivityLog;

/**
 * Postgres-backed {@link ActivityLog}, active when {@code qlawkus.cognition.backend=pgvector}.
 * Chosen at boot by {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(PgActivityLog.class)
public class PgActivityLog implements ActivityLog {

    private final ActivityLogRepository repository;
    private final PgWriteProbe writeProbe;
    private final int retentionDays;
    private final Clock clock;

    protected PgActivityLog() {
        this.repository = null;
        this.writeProbe = null;
        this.retentionDays = MarkdownActivityLog.MIN_RETENTION_DAYS;
        this.clock = Clock.systemUTC();
    }

    @Inject
    public PgActivityLog(ActivityLogRepository repository, PgWriteProbe writeProbe, ActivityConfig config) {
        this(repository, writeProbe, config.retentionDays(), Clock.systemUTC());
    }

    PgActivityLog(ActivityLogRepository repository, PgWriteProbe writeProbe, int retentionDays, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.writeProbe = Objects.requireNonNull(writeProbe, "writeProbe must not be null");
        this.retentionDays = Math.clamp(retentionDays, MarkdownActivityLog.MIN_RETENTION_DAYS,
                MarkdownActivityLog.MAX_RETENTION_DAYS);
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void record(ActivityEntry entry) {
        Objects.requireNonNull(entry, "entry must not be null");
        repository.insert(entry);
        repository.pruneBefore(clock.instant().minus(Duration.ofDays(retentionDays)));
    }

    @Override
    public List<ActivityEntry> recent(ActivityQuery query) {
        return repository.recent(query);
    }

    @Override
    public void verifyWritable() {
        writeProbe.verify(PgWriteProbe.Table.ACTIVITY_LOG);
    }
}
