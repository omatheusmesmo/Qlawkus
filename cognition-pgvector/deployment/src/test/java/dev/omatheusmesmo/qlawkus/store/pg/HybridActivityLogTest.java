package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;

class HybridActivityLogTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    @Test
    void hybridActivityLogDelegatesToPostgresRepositoryAndProbesTable() {
        FakeRepository repository = new FakeRepository();
        RecordingWriteProbe probe = new RecordingWriteProbe();
        HybridActivityLog log = new HybridActivityLog(repository, probe, 14, Clock.fixed(NOW, ZoneOffset.UTC));

        ActivityEntry entry = new ActivityEntry(NOW, ActivityKind.ROUTINE, "routine-weekly", "sent", 900,
                "telegram", "qlawkus-shared");
        log.record(entry);
        log.verifyWritable();

        assertEquals(List.of(entry), log.recent(ActivityQuery.all(10)));
        assertTrue(repository.pruned);
        assertEquals(List.of(PgWriteProbe.Table.ACTIVITY_LOG), probe.probed);
    }

    private static final class FakeRepository extends ActivityLogRepository {

        private final List<ActivityEntry> rows = new ArrayList<>();
        private boolean pruned;

        @Override
        public void insert(ActivityEntry entry) {
            rows.addFirst(entry);
        }

        @Override
        public List<ActivityEntry> recent(ActivityQuery query) {
            return List.copyOf(rows);
        }

        @Override
        public void pruneBefore(Instant cutoff) {
            pruned = true;
            rows.removeIf(entry -> entry.when().isBefore(cutoff));
        }
    }
}
