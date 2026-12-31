package dev.omatheusmesmo.qlawkus.cognition.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.dto.Contradiction;
import dev.omatheusmesmo.qlawkus.dto.FactView;

/** Only the owner ends a contradiction, and no decision ever costs both facts. */
class ContradictionDecisionsTest {

    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @TempDir
    Path root;

    private final MemoryAdminService memory = mock();
    private FactContradictions found;
    private ContradictionDecisions decisions;

    @BeforeEach
    void start() {
        found = new FactContradictions(root.resolve(FactContradictions.FILE_NAME), CLOCK);
        decisions = new ContradictionDecisions(found, memory, CLOCK);
    }

    @Test
    void whatTheOwnerSaidComesFirstAndThenTheNewer() {
        FactView observed = stored("a", "observed", NOW);
        FactView owner = stored("b", "owner", NOW.minusSeconds(60));
        FactView undated = stored("c", null, null);
        FactView old = stored("d", "external", NOW.minusSeconds(90));
        FactView newer = stored("f", "inferred", NOW);
        found.add("a", "b");
        found.add("c", "d");
        found.add("d", "f");

        assertEquals(List.of(new Contradiction(owner, observed), new Contradiction(old, undated),
                new Contradiction(newer, old)), decisions.open(10));
        assertEquals(1, decisions.open(1).size());
    }

    @Test
    void aPairWithAFactThatIsGoneOrExpiredIsNotShown() {
        stored("a", "owner", NOW);
        when(memory.fact("b")).thenReturn(
                Optional.of(new FactView("b", "Fact b", "remember-tool", "owner", NOW.minusSeconds(60), NOW)));
        found.add("a", "b");
        found.add("a", "gone");

        assertEquals(List.of(), decisions.open(10));
        assertFalse(decisions.keep("a", "b"));
        assertFalse(decisions.keep("gone", "a"), "the fact to keep has to be there");
        verify(memory, never()).deleteFact(anyString());
    }

    @Test
    void theFactThatIsNotKeptIsForgottenAndTheOtherOneIsSafeAfterwards() {
        stored("a", "owner", NOW);
        stored("b", "observed", NOW);
        when(memory.deleteFact("b")).then(forgotten -> {
            when(memory.fact("b")).thenReturn(Optional.empty());
            return true;
        });
        found.add("a", "b");

        assertTrue(decisions.keep("a", "b"));
        assertFalse(decisions.keep("b", "a"), "a second window still shows the pair");

        verify(memory).deleteFact("b");
        verify(memory, never()).deleteFact("a");
        assertEquals(List.of(), decisions.open(10));
    }

    @Test
    void twoFactsThatDoNotContradictEachOtherAreNotDecidedOn() {
        stored("a", "owner", NOW);
        stored("b", "observed", NOW);

        assertFalse(decisions.keep("a", "b"));
        assertFalse(decisions.keepBoth("a", "b"));

        verify(memory, never()).deleteFact(anyString());
    }

    @Test
    void bothStayWhenBothAreRight() {
        stored("a", "owner", NOW);
        stored("b", "observed", NOW);
        found.add("a", "b");

        assertTrue(decisions.keepBoth("b", "a"));

        assertEquals(List.of(), decisions.open(10));
        assertFalse(decisions.keep("a", "b"), "it was settled");
        verify(memory, never()).deleteFact(anyString());
    }

    private FactView stored(String id, String origin, Instant savedAt) {
        FactView fact = new FactView(id, "Fact " + id, "remember-tool", origin, savedAt, null);
        when(memory.fact(id)).thenReturn(Optional.of(fact));
        return fact;
    }
}
