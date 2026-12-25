package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;

class ExpiredFactDroppedTest {

    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    private static Content content(String text, String validUntil) {
        Metadata metadata = new Metadata();
        if (validUntil != null) {
            metadata.put(FactExpiry.KEY, validUntil);
        }
        return Content.from(TextSegment.from(text, metadata));
    }

    private static List<String> texts(List<Content> contents) {
        return contents.stream().map(content -> content.textSegment().text()).toList();
    }

    @Test
    void anExpiredFactIsNotInjectedAndTheOthersAre() {
        ContentRetriever delegate = query -> List.of(
                content("expired", FactExpiry.stamp(NOW.minusSeconds(60))),
                content("fresh", FactExpiry.stamp(NOW.plusSeconds(3600))),
                content("durable", null),
                content("garbled", "next tuesday"));

        ContentRetriever filtered = new ExpiredFactFilter(delegate, () -> NOW);

        assertEquals(List.of("fresh", "durable", "garbled"), texts(filtered.retrieve(Query.from("anything"))));
    }

    @Test
    void aFactExactlyAtItsInstantIsAlreadyExpired() {
        ContentRetriever delegate = query -> List.of(content("edge", FactExpiry.stamp(NOW)));

        assertEquals(List.of(), texts(new ExpiredFactFilter(delegate, () -> NOW).retrieve(Query.from("q"))));
    }
}
