package dev.omatheusmesmo.qlawkus.activity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MarkdownActivityLogTest {

    private static final Instant DAY_ONE = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant DAY_TWO = Instant.parse("2026-12-02T09:15:00Z");

    @TempDir
    Path root;

    @Test
    void recordsAndReadsEntriesNewestFirstAcrossDayFiles() {
        Clock clock = Clock.fixed(DAY_TWO, ZoneOffset.UTC);
        MarkdownActivityLog log = new MarkdownActivityLog(root, 14, 100, clock);

        log.record(new ActivityEntry(DAY_ONE, ActivityKind.JOB, "memory-review", "ok", 120, null, null));
        log.record(new ActivityEntry(DAY_ONE.plusSeconds(60), ActivityKind.ROUTINE, "routine-weekly", "sent", 850,
                "telegram", "qlawkus-shared"));
        log.record(new ActivityEntry(DAY_TWO, ActivityKind.SCHEDULED_TASK, "qlawkus-task-1", "queued", 340,
                "discord", "discord:99"));

        assertTrue(Files.isRegularFile(root.resolve("2026-12-01.jsonl")));
        assertTrue(Files.isRegularFile(root.resolve("2026-12-02.jsonl")));

        List<ActivityEntry> entries = new MarkdownActivityLog(root, 14, 100, clock).recent(ActivityQuery.all(10));
        assertEquals(3, entries.size());
        assertEquals("qlawkus-task-1", entries.get(0).name());
        assertEquals("routine-weekly", entries.get(1).name());
        assertEquals("memory-review", entries.get(2).name());
    }

    @Test
    void filtersByKindOutcomeAndLimit() {
        Clock clock = Clock.fixed(DAY_TWO, ZoneOffset.UTC);
        MarkdownActivityLog log = new MarkdownActivityLog(root, 14, 100, clock);

        log.record(new ActivityEntry(DAY_ONE, ActivityKind.CREW, "abc123", "done", 2000, "telegram",
                "qlawkus-crew-abc123"));
        log.record(new ActivityEntry(DAY_ONE.plusSeconds(10), ActivityKind.CREW, "def456", "failed", 500, "discord",
                "qlawkus-crew-def456"));
        log.record(new ActivityEntry(DAY_TWO, ActivityKind.HEARTBEAT, "heartbeat", "observed", 450, "telegram",
                "qlawkus-heartbeat"));
        log.record(new ActivityEntry(DAY_TWO.plusSeconds(10), ActivityKind.HEARTBEAT, "heartbeat", "failed", 250,
                "telegram", "qlawkus-heartbeat"));

        List<ActivityEntry> crews = log.recent(new ActivityQuery(ActivityKind.CREW, null, 10));
        assertEquals(2, crews.size());
        assertEquals("def456", crews.get(0).name());

        List<ActivityEntry> failed = log.recent(new ActivityQuery(null, "failed", 10));
        assertEquals(2, failed.size());
        assertEquals(ActivityKind.HEARTBEAT, failed.get(0).kind());
        assertEquals(ActivityKind.CREW, failed.get(1).kind());

        List<ActivityEntry> crewFailed = log.recent(new ActivityQuery(ActivityKind.CREW, "failed", 1));
        assertEquals(1, crewFailed.size());
        assertEquals("def456", crewFailed.get(0).name());
    }

    @Test
    void boundsEntriesPerDayFileAndKeepsNewest() throws IOException {
        Clock clock = Clock.fixed(DAY_ONE, ZoneOffset.UTC);
        MarkdownActivityLog log = new MarkdownActivityLog(root, 14, 3, clock);

        for (int i = 0; i < 5; i++) {
            log.record(new ActivityEntry(DAY_ONE.plusSeconds(i), ActivityKind.JOB, "job-" + i, "ok", i * 10L, null,
                    null));
        }

        List<String> lines = Files.readAllLines(root.resolve("2026-12-01.jsonl"));
        assertEquals(3, lines.size());

        List<ActivityEntry> entries = log.recent(ActivityQuery.all(10));
        assertEquals(List.of("job-4", "job-3", "job-2"), entries.stream().map(ActivityEntry::name).toList());
    }

    @Test
    void prunesDayFilesOlderThanRetention() throws IOException {
        Instant now = Instant.parse("2026-12-15T12:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        Files.createDirectories(root);
        Files.writeString(root.resolve("2026-11-30.jsonl"), "{}\n");
        Files.writeString(root.resolve("2026-12-01.jsonl"), "{}\n");
        Files.writeString(root.resolve("notes.txt"), "keep non-activity files untouched\n");

        MarkdownActivityLog log = new MarkdownActivityLog(root, 14, 100, clock);
        log.record(new ActivityEntry(now, ActivityKind.HEARTBEAT, "heartbeat", "no_op", 80, null,
                "qlawkus-heartbeat"));

        assertFalse(Files.exists(root.resolve("2026-11-30.jsonl")));
        assertTrue(Files.exists(root.resolve("2026-12-01.jsonl")));
        assertTrue(Files.exists(root.resolve("2026-12-15.jsonl")));
        assertTrue(Files.exists(root.resolve("notes.txt")));
    }

    @Test
    void skipsCorruptLinesWithoutFailingReads() throws IOException {
        Clock clock = Clock.fixed(DAY_ONE, ZoneOffset.UTC);
        MarkdownActivityLog log = new MarkdownActivityLog(root, 14, 100, clock);
        log.record(new ActivityEntry(DAY_ONE, ActivityKind.JOB, "memory-review", "ok", 10, null, null));
        Files.writeString(root.resolve("2026-12-01.jsonl"),
                Files.readString(root.resolve("2026-12-01.jsonl")) + "{bad json\n");

        List<ActivityEntry> entries = log.recent(ActivityQuery.all(10));
        assertEquals(1, entries.size());
        assertEquals("memory-review", entries.get(0).name());
    }

    @Test
    void verifiesWritabilityWithoutLeavingAProbeFile() {
        MarkdownActivityLog log = new MarkdownActivityLog(root, 14, 100, Clock.systemUTC());
        log.verifyWritable();
        assertFalse(Files.exists(root.resolve(".probe")));
    }
}
