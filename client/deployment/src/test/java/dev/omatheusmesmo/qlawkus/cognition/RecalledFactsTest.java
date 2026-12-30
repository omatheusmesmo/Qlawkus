package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;

class RecalledFactsTest {

    private static final Map<String, String> LATER_PART = Map.of("factHash", "781e937d822e41a5e7601b89b493f046", "chunkIndex",
            "1");

    private final FactStore facts = mock(FactStore.class);

    @Test
    void theIdIsOfTheFactAndNotOfTheFrameTheModelSees() {
        TextSegment outside = TextSegment.from("The page says hello", Metadata.from(Map.of("origin", "external")));

        List<Content> shown = new OutsideMemoryRetriever(retriever(outside)).retrieve(Query.from("hello"));

        assertEquals(List.of(FactChunker.factId("The page says hello")), RecalledFacts.idsIn(shown));
        assertEquals(Map.of("origin", "external"), outside.metadata().toMap(), "the segment belongs to the store");
    }

    @Test
    void aMessageNamesEachFactOnceInTheOrderItWasRecalled() {
        List<Content> recalled = retriever(TextSegment.from("Second"), TextSegment.from("First"), TextSegment.from("Second"))
                .retrieve(Query.from("which?"));

        UserMessage message = (UserMessage) RecalledFacts.keepOn(UserMessage.from("which?"), recalled);

        assertEquals("which?", message.singleText());
        assertEquals(List.of(FactChunker.factId("Second"), FactChunker.factId("First")), RecalledFacts.of(message));
        UserMessage untouched = UserMessage.from("which?");
        assertSame(untouched, RecalledFacts.keepOn(untouched, List.of()));
        assertEquals(List.of(), RecalledFacts.of(untouched));
    }

    @Test
    void aPartThatDoesNotSayItsFactIsLookedUpAndGetsNoIdWhenItIsInDoubt() {
        TextSegment part = TextSegment.from("the end of a long fact", Metadata.from(LATER_PART));
        FactView whole = new FactView("the-id", "A long fact and the end of a long fact", null, null, null, null);
        FactQuery query = new FactQuery(0, 1, "the end of a long fact", null);

        when(facts.list(query)).thenReturn(new FactPage(List.of(whole), 0, 1, 1));
        assertEquals(List.of("the-id"), RecalledFacts.idsIn(retriever(part).retrieve(Query.from("end"))));
        when(facts.list(query)).thenReturn(new FactPage(List.of(whole), 0, 1, 2));
        assertEquals(List.of(), RecalledFacts.idsIn(retriever(part).retrieve(Query.from("end"))));
        when(facts.list(any())).thenThrow(new IllegalStateException("database is down"));
        assertEquals(1, retriever(part).retrieve(Query.from("end")).size(), "the fact is still recalled");
    }

    private FactIdRetriever retriever(TextSegment... found) {
        return new FactIdRetriever(query -> List.of(found).stream().map(Content::from).toList(), facts);
    }
}
