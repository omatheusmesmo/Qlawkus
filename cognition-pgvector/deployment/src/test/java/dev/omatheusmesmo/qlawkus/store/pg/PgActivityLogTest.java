package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgActivityLogTest {

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @Inject
    ActivityLog activityLog;

    @Inject
    ActivityLogRepository repository;

    @BeforeEach
    @AfterEach
    void emptyTable() {
        repository.deleteAll();
    }

    @Test
    void selectsPgActivityLogOnPgvectorBackend() {
        assertInstanceOf(PgActivityLog.class, ClientProxy.unwrap(activityLog));
    }

    @Test
    void recordsQueriesFiltersNewestFirstAndPrunesOlderEntries() {
        activityLog.record(new ActivityEntry(BASE.minus(20, ChronoUnit.DAYS), ActivityKind.JOB, "old-job", "ok",
                100, null, null));
        activityLog.record(new ActivityEntry(BASE.minusSeconds(120), ActivityKind.CREW, "crew-1", "done", 2400,
                "telegram", "qlawkus-crew-crew-1"));
        activityLog.record(new ActivityEntry(BASE.minusSeconds(60), ActivityKind.HEARTBEAT, "heartbeat", "failed",
                310, "discord", "qlawkus-heartbeat"));
        activityLog.record(new ActivityEntry(BASE, ActivityKind.SCHEDULED_TASK, "qlawkus-task-9", "queued", 520,
                "telegram", "telegram:42"));

        List<ActivityEntry> all = activityLog.recent(ActivityQuery.all(10));
        assertEquals(3, all.size());
        assertEquals("qlawkus-task-9", all.get(0).name());
        assertEquals("heartbeat", all.get(1).name());
        assertEquals("crew-1", all.get(2).name());

        List<ActivityEntry> crews = activityLog.recent(new ActivityQuery(ActivityKind.CREW, null, 10));
        assertEquals(1, crews.size());
        assertEquals("qlawkus-crew-crew-1", crews.getFirst().conversationId());

        List<ActivityEntry> failed = activityLog.recent(new ActivityQuery(null, "failed", 10));
        assertEquals(1, failed.size());
        assertEquals(ActivityKind.HEARTBEAT, failed.getFirst().kind());

        List<ActivityEntry> limited = activityLog.recent(ActivityQuery.all(2));
        assertEquals(2, limited.size());
    }

    @Test
    void verifyWritableProbesTheActivityLogTable() {
        activityLog.verifyWritable();
    }
}
