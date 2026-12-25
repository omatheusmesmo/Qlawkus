package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JournalSummary;

/**
 * Unit test for the hybrid episodic backend: every write must land in the dated {@code .md} files
 * (the source of truth) AND be mirrored into the {@code Journal} table, while reads go through the
 * table. Uses a fake {@link JournalRepository} (in-memory, no database), so the file/mirror logic is
 * exercised without Postgres.
 */
class HybridEpisodicStoreTest {

    @TempDir
    Path tempDir;

    private HybridEpisodicStore store(FakeJournals journals) {
        return new HybridEpisodicStore(tempDir.toString(), journals, new RecordingWriteProbe());
    }

    private long markdownFileCount() throws IOException {
        try (Stream<Path> files = Files.list(tempDir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".md")).count();
        }
    }

    @Test
    void storeWritesFileAndMirrorsToTable() throws IOException {
        FakeJournals journals = new FakeJournals();
        HybridEpisodicStore store = store(journals);
        LocalDate date = LocalDate.of(2026, 6, 19);

        store.storeEpisode(date, "Discussed episodic backends.", 8);

        assertEquals(1, markdownFileCount());
        assertTrue(Files.isRegularFile(tempDir.resolve("2026-06-19.md")));
        assertEquals(1, journals.count());
        assertEquals(date, journals.listJournals().get(0).date());
    }

    @Test
    void storeSkipsWhenDayAlreadyMirrored() throws IOException {
        FakeJournals journals = new FakeJournals();
        journals.store(LocalDate.of(2026, 6, 19), "already there", 1);
        HybridEpisodicStore store = store(journals);

        store.storeEpisode(LocalDate.of(2026, 6, 19), "should be skipped", 2);

        assertEquals(0, markdownFileCount());
        assertEquals(1, journals.count());
    }

    @Test
    void deleteForDateRemovesTheFileAndTheMirroredRow() throws IOException {
        FakeJournals journals = new FakeJournals();
        HybridEpisodicStore store = store(journals);
        LocalDate date = LocalDate.of(2026, 6, 19);
        store.storeEpisode(date, "Consolidation failed for 2026-06-19: boom", 8);

        assertTrue(store.deleteForDate(date));

        assertEquals(0, markdownFileCount());
        assertEquals(0, journals.count());
        assertFalse(store.deleteForDate(date));
    }

    @Test
    void readsGoThroughTableAndCarryDatabaseIds() {
        FakeJournals journals = new FakeJournals();
        HybridEpisodicStore store = store(journals);

        store.storeEpisode(LocalDate.of(2026, 6, 19), "monday", 3);

        JournalSummary summary = store.listJournals().get(0);
        assertEquals(1L, summary.id());
        assertEquals(1, store.count());
        assertTrue(store.existsForDate(LocalDate.of(2026, 6, 19)));
        assertFalse(store.existsForDate(LocalDate.of(2026, 6, 20)));
    }

    @Test
    void purgeAllDeletesFilesAndDelegatesToTable() throws IOException {
        FakeJournals journals = new FakeJournals();
        HybridEpisodicStore store = store(journals);
        store.storeEpisode(LocalDate.of(2026, 6, 18), "one", 1);
        store.storeEpisode(LocalDate.of(2026, 6, 19), "two", 1);

        long purged = store.purgeAll();

        assertEquals(2, purged);
        assertEquals(0, markdownFileCount());
        assertEquals(0, journals.count());
    }

    /** Fake repository: in-memory journals keyed by date, no EntityManager or Panache. */
    private static final class FakeJournals extends JournalRepository {

        private final List<JournalSummary> rows = new ArrayList<>();
        private long sequence = 0;

        @Override
        public boolean existsForDate(LocalDate date) {
            return rows.stream().anyMatch(j -> j.date().equals(date));
        }

        @Override
        public void store(LocalDate date, String summary, int messageCount) {
            if (existsForDate(date)) {
                return;
            }
            rows.add(new JournalSummary(++sequence, date, summary, messageCount, Instant.now()));
        }

        @Override
        public List<JournalSummary> listJournals() {
            return List.copyOf(rows);
        }

        @Override
        public long count() {
            return rows.size();
        }

        @Override
        public boolean deleteForDate(LocalDate date) {
            return rows.removeIf(j -> j.date().equals(date));
        }

        @Override
        public long deleteAll() {
            long n = rows.size();
            rows.clear();
            return n;
        }
    }

    @Test
    void verifyWritableAsksAboutTheMirrorTable() {
        RecordingWriteProbe probe = new RecordingWriteProbe();

        new HybridEpisodicStore(tempDir.toString(), new FakeJournals(), probe).verifyWritable();

        assertEquals(List.of(PgWriteProbe.Table.JOURNAL), probe.probed,
                "hybrid writes both sides, so readiness must ask about the table as well as the files");
    }

    @Test
    void aRootThatCannotBeWrittenFailsTheProbe() throws IOException {
        RecordingWriteProbe probe = new RecordingWriteProbe();
        HybridEpisodicStore store = new HybridEpisodicStore(tempDir.toString(), new FakeJournals(), probe);
        Files.setPosixFilePermissions(tempDir, PosixFilePermissions.fromString("r-x------"));
        try {
            assumeFalse(Files.isWritable(tempDir), "running as root, which ignores directory permissions");
            assertThrows(UncheckedIOException.class, store::verifyWritable,
                    "the files are the source of truth, so a read-only root must fail even if pg is fine");
        } finally {
            Files.setPosixFilePermissions(tempDir, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void aTableThatCannotBeWrittenFailsTheProbe() {
        RecordingWriteProbe probe = new RecordingWriteProbe("no INSERT privilege");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                new HybridEpisodicStore(tempDir.toString(), new FakeJournals(), probe)::verifyWritable);

        assertEquals("no INSERT privilege", refused.getMessage());
    }
}
