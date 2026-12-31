package dev.omatheusmesmo.qlawkus.cognition.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.cognition.review.FactContradictions.Pair;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactStore;

/** The pairs outlive a restart, and end with the facts they are made of. */
class FactContradictionsTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-01T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path root;

    private final FactStore facts = mock();
    private Path file;
    private FactContradictions found;

    @BeforeEach
    void start() {
        file = root.resolve("state").resolve(FactContradictions.FILE_NAME);
        found = new FactContradictions(file, CLOCK);
    }

    @Test
    void aPairIsTheSameInBothOrdersAndOutlivesARestart() {
        found.add("b", "a");
        found.add("a", "b");

        FactContradictions restarted = new FactContradictions(file, CLOCK);

        assertEquals(List.of(new Pair("a", "b")), restarted.open());
        assertTrue(restarted.isKnown("b", "a"));
        assertFalse(restarted.isKnown("a", "c"));
    }

    @Test
    void aPairEndsWithEitherOfItsFacts() {
        found.add("a", "b");
        found.add("c", "d");
        found.add("e", "f");
        stored("a", "b", "c", "f");

        assertEquals(1, found.prune(facts));

        assertEquals(List.of(new Pair("a", "b")), new FactContradictions(file, CLOCK).open());
    }

    @Test
    void aPairTheOwnerSettledIsKnownButNoLongerWaits() {
        found.add("a", "b");
        found.add("c", "d");
        stored("a", "b", "c", "d");

        assertTrue(found.settle("b", "a"));
        found.add("a", "b");

        FactContradictions restarted = new FactContradictions(file, CLOCK);
        assertEquals(List.of(new Pair("c", "d")), restarted.open());
        assertTrue(restarted.isKnown("a", "b"), "so the review does not ask about it again");
        assertEquals(1, restarted.prune(facts));
        assertFalse(restarted.settle("a", "b"), "it was settled before");
        assertFalse(restarted.settle("a", "c"), "nobody found this pair");
    }

    @Test
    void aDecisionThatCouldNotBeWrittenIsStillWaiting() throws IOException {
        found.add("a", "b");
        Files.delete(file);
        Files.delete(file.getParent());
        Files.writeString(file.getParent(), "in the way");

        assertThrows(RuntimeException.class, () -> found.settle("a", "b"));

        assertEquals(List.of(new Pair("a", "b")), found.open());
    }

    @Test
    void withNoPairTheFactsAreNotRead() {
        assertEquals(0, found.prune(facts));

        verifyNoInteractions(facts);
        assertFalse(Files.exists(file));
    }

    @Test
    void aFileThatCannotBeReadCountsAsEmptyAndIsWrittenAgain() throws IOException {
        found.add("a", "b");
        found.add("c", "d");
        String saved = Files.readString(file);
        int last = saved.lastIndexOf("2026-03-01T10:00:00Z");
        Files.writeString(file, saved.substring(0, last) + "yesterday" + saved.substring(last + 20));

        FactContradictions restarted = new FactContradictions(file, CLOCK);

        assertEquals(List.of(), restarted.open());
        restarted.add("c", "d");
        assertEquals(List.of(new Pair("c", "d")), new FactContradictions(file, CLOCK).open());
    }

    @Test
    void aPairThatCouldNotBeWrittenIsFoundAgain() throws IOException {
        Files.writeString(root.resolve("state"), "in the way");

        assertThrows(RuntimeException.class, () -> found.add("a", "b"));

        assertFalse(found.isKnown("a", "b"));
    }

    private void stored(String... ids) {
        when(facts.listAll()).thenReturn(Stream.of(ids)
                .map(id -> new FactView(id, "A fact", "remember-tool", "owner", null, null)).toList());
    }
}
