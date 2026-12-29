package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.canary.Canary;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactStore;

class OutageRecallTest {

    private static final RuntimeException DEGRADED = new IllegalStateException("DEGRADED");

    private final FactStore facts = mock(FactStore.class);
    private final AgentConfig config = mock(AgentConfig.class);
    private final AgentConfig.ActiveMemory activeMemory = mock(AgentConfig.ActiveMemory.class);
    private final OutageRecall outage = new OutageRecall(facts, config);
    private final ContentRetriever recall = new OutageRetriever(query -> {
        throw DEGRADED;
    }, outage);

    @BeforeEach
    void theDefaults() {
        when(config.activeMemory()).thenReturn(activeMemory);
        when(activeMemory.outageResults()).thenReturn(20);
        when(config.memory()).thenReturn(mock(AgentConfig.Memory.class));
        when(facts.newestFacts(anyInt())).thenReturn(List.of(TextSegment.from("User's dentist is in room 34",
                new Metadata().put(FactStore.STORED_AT, "2026-03-02T09:00:00Z")),
                TextSegment.from("User's dentist is on holiday",
                        new Metadata().put(FactExpiry.KEY, FactExpiry.stamp(Instant.EPOCH)))));
    }

    @Test
    void theSearchToolReturnsTheFactsThatStillHoldWithTheirDates() {
        when(facts.searchFacts(any(), anyInt(), anyDouble())).thenThrow(DEGRADED);
        SearchMemoriesTool tool = new SearchMemoriesTool(facts, config, new AgentDeliveryContext(),
                mock(WorkerMemoryPolicy.class), outage, Canary.off());

        assertEquals(List.of("User's dentist is in room 34 (saved 2026-03-02T09:00:00Z)"), tool.searchMemories("dentist"));
    }

    @Test
    void theLookupKeepsItsOwnFailureWhenTheFactsCannotBeReadEither() {
        when(facts.newestFacts(anyInt())).thenThrow(new IllegalStateException("no database"));

        assertSame(DEGRADED, assertThrows(RuntimeException.class, () -> recall.retrieve(Query.from("dentist"))));
        assertEquals(List.of(), new BestEffortRetriever(recall).retrieve(Query.from("dentist")));
    }

    @Test
    void zeroTurnsItOff() {
        when(activeMemory.outageResults()).thenReturn(0);

        assertSame(DEGRADED, assertThrows(RuntimeException.class, () -> recall.retrieve(Query.from("dentist"))));
        verify(facts, never()).newestFacts(anyInt());
    }

    @Test
    void aLookupThatWorksIsLeftAlone() {
        assertEquals(List.of(), new OutageRetriever(query -> List.of(), outage).retrieve(Query.from("dentist")));
        verify(facts, never()).newestFacts(anyInt());
    }
}
