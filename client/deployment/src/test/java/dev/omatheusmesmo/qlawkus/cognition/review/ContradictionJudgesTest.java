package dev.omatheusmesmo.qlawkus.cognition.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** A contradiction is remembered and nothing else, and a judge that fails remembers nothing. */
class ContradictionJudgesTest {

    private static final String PREFERENCE = "The user prefers the dark theme";
    private static final String CORRECTION = "The user no longer prefers the dark theme";

    @TempDir
    Path root;

    private final FactStore facts = mock();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final List<String> asked = new ArrayList<>();
    private FactContradictions found;

    @BeforeEach
    void start() {
        found = new FactContradictions(root.resolve(FactContradictions.FILE_NAME), Clock.systemUTC());
        stored(PREFERENCE, MemorySource.REMEMBER_TOOL);
        stored(CORRECTION, MemorySource.SEMANTIC_EXTRACTOR);
    }

    @Test
    void aContradictionIsRememberedAndNotAskedAboutAgain() {
        ContradictionJudges judges = judges((fact, other) -> true);

        judges.look(PREFERENCE, CORRECTION);
        judges.look(CORRECTION, PREFERENCE);

        assertEquals(List.of(PREFERENCE + "|" + CORRECTION + "|" + WorkloadContext.BATCH), asked);
        assertEquals(List.of(FactContradictions.Pair.of(FactChunker.factId(PREFERENCE), FactChunker.factId(CORRECTION))),
                found.pairs());
        assertEquals(1, count(AgentMeters.GATE_PASS));
    }

    @Test
    void factsThatGoTogetherAreNotRemembered() {
        judges((fact, other) -> false).look(PREFERENCE, CORRECTION);

        assertEquals(List.of(), found.pairs());
        assertEquals(1, count(AgentMeters.GATE_SKIP));
    }

    @Test
    void aJudgeThatFailsRemembersNothingAndTheReviewGoesOn() {
        judges((fact, other) -> {
            throw new IllegalStateException("decision model unavailable");
        }).look(PREFERENCE, CORRECTION);

        assertEquals(List.of(), found.pairs());
        assertEquals(1, count(AgentMeters.GATE_ERROR));
    }

    @Test
    void aJournalOrAMessageSaysWhatWasTrueThen() {
        String journal = "On that day the user chose the dark theme";
        String message = "USER: I like the dark theme";
        stored(journal, MemorySource.EPISODIC_CONSOLIDATOR);
        stored(message, MemorySource.TRANSCRIPT);
        ContradictionJudges judges = judges((fact, other) -> true);

        judges.look(journal, CORRECTION);
        judges.look(CORRECTION, message);
        judges.look(CORRECTION, "A fact deleted meanwhile");

        assertEquals(List.of(), asked);
        assertEquals(List.of(), found.pairs());
    }

    @Test
    void withoutAModelNothingIsReported() {
        assertFalse(new NoContradictionJudge().contradicts(PREFERENCE, CORRECTION));
    }

    private ContradictionJudges judges(ContradictionJudge judge) {
        return new ContradictionJudges((fact, other) -> {
            asked.add(fact + "|" + other + "|" + WorkloadContext.current());
            return judge.contradicts(fact, other);
        }, found, facts, new AgentMeters(registry));
    }

    private void stored(String text, MemorySource source) {
        String id = FactChunker.factId(text);
        when(facts.get(id)).thenReturn(Optional.of(new FactView(id, text, source.value(), "owner", null, null)));
    }

    private double count(String outcome) {
        return registry.get(AgentMeters.TURN_GATE).tags("question", "contradicting-fact", "outcome", outcome).counter()
                .count();
    }
}
