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
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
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

    @Test
    void aFactThatWaitsForItsVectorIsFoundByItsWords() {
        remembers("User has a cat", "User likes tea", "User's dentist is in room 34", "User plays chess");
        waits("User's dentist is in room 34", "User has a cat");

        assertEquals(List.of("User likes tea", "User's dentist is in room 34"),
                texts(finding(segment("User likes tea")).retrieve(Query.from("When does the user see the dentist?"))));
        when(facts.searchFacts(any(), anyInt(), anyDouble())).thenReturn(List.of(segment("User likes tea")));
        SearchMemoriesTool tool = new SearchMemoriesTool(facts, config, new AgentDeliveryContext(),
                mock(WorkerMemoryPolicy.class), outage, Canary.off());
        assertEquals(List.of("User likes tea", "User's dentist is in room 34"), tool.searchMemories("user dentist"));
    }

    @Test
    void onlyAFewAreAddedTheOnesWithTheRarestWordFirst() {
        String[] texts = { "tea one", "tea two", "dentist tea", "tea three", "tea four" };
        String[] others = IntStream.range(0, 200).mapToObj(i -> "note " + i).toArray(String[]::new);
        remembers(Stream.of(texts, others).flatMap(Stream::of).toArray(String[]::new));
        waits(texts);

        List<String> added = texts(finding().retrieve(Query.from("tea or dentist")));

        assertEquals(OutageRecall.ADDED, added.size());
        assertEquals("dentist tea", added.getFirst());
    }

    @Test
    void oneThatWasFoundAlreadyOrNoLongerHoldsIsNotAdded() {
        TextSegment found = TextSegment.from("room 34", new Metadata().put("factText", "User's dentist is in room 34"));
        TextSegment expired = TextSegment.from("User's dentist is on holiday",
                new Metadata().put(FactExpiry.KEY, FactExpiry.stamp(Instant.EPOCH)));
        when(facts.waitingFacts(anyInt())).thenReturn(List.of(segment("User's dentist is in room 34"), expired));

        assertEquals(List.of("room 34"), texts(finding(found).retrieve(Query.from("dentist"))));
    }

    @Test
    void whatWasFoundIsNotLostWhenTheWaitingFactsCannotBeRead() {
        when(facts.waitingFacts(anyInt())).thenThrow(new IllegalStateException("no database"));

        assertEquals(List.of("User likes tea"), texts(finding(segment("User likes tea")).retrieve(Query.from("dentist"))));
    }

    @Test
    void zeroTurnsOffTheWaitingFactsToo() {
        when(activeMemory.outageResults()).thenReturn(0);
        waits("User's dentist is in room 34");

        assertEquals(List.of(), finding().retrieve(Query.from("dentist")));
    }

    private ContentRetriever finding(TextSegment... found) {
        return new OutageRetriever(query -> Stream.of(found).map(Content::from).toList(), outage);
    }

    private void remembers(String... texts) {
        when(facts.newestFacts(anyInt())).thenReturn(Stream.of(texts).map(OutageRecallTest::segment).toList());
    }

    private void waits(String... texts) {
        when(facts.waitingFacts(anyInt())).thenReturn(Stream.of(texts).map(OutageRecallTest::segment).toList());
    }

    private static TextSegment segment(String text) {
        return TextSegment.from(text);
    }

    private static List<String> texts(List<Content> contents) {
        return contents.stream().map(content -> content.textSegment().text()).toList();
    }
}
