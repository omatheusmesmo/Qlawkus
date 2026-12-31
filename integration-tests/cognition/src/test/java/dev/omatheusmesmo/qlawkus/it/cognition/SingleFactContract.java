package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.segment.TextSegment;
import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;

/** What the owner sees of one fact is the same whichever store keeps it. */
abstract class SingleFactContract {

    private static final String LONG_FACT = "The owner keeps the house manual in room 34. "
            + "The building has two entrances. ".repeat(50).strip();

    WireMock wiremock;

    abstract FactStore store();

    abstract void clear();

    @BeforeEach
    void startEmpty() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        clear();
    }

    @Test
    void factsAreListedNewestFirstInPages() {
        save("Oldest", "2026-01-01T10:00:00Z");
        save("Newest", "2026-03-01T10:00:00.500Z");
        save("Middle", "2026-03-01T10:00:00Z");
        store().store("Undated", Map.of("source", "remember-tool", "createdAt", "unreadable"));

        FactPage first = store().list(new FactQuery(0, 3, null, null));

        assertEquals(List.of("Newest", "Middle", "Oldest"), texts(first));
        assertEquals(4, first.total());
        assertEquals(List.of("Undated"), texts(store().list(new FactQuery(1, 3, null, null))));
        FactPage past = store().list(new FactQuery(9, 3, null, null));
        assertEquals(List.of(), past.facts());
        assertEquals(4, past.total());
    }

    @Test
    void aFactCarriesWhatIsKnownAboutIt() {
        store().store("  The door code changes on Friday\n", Map.of("source", "remember-tool", "origin", "observed",
                FactStore.STORED_AT, "2026-03-02T09:00:00Z", FactExpiry.KEY, "1000"));

        FactView fact = store().list(FactQuery.first()).facts().getFirst();

        assertEquals(new FactView(FactChunker.factId("The door code changes on Friday"), "The door code changes on Friday",
                "remember-tool", "observed", Instant.parse("2026-03-02T09:00:00Z"), Instant.ofEpochMilli(1000)), fact);
        assertEquals(fact, store().get(fact.id()).orElseThrow());
        assertTrue(store().get(FactChunker.factId("Something else")).isEmpty());
    }

    @Test
    void theFilterIgnoresCaseAndAccentsAndTakesEverySignLiterally() {
        Stream.of("Prefers café in SÃO Paulo", "Pays 100% upfront", "Uses snake_case names", "Pays 1000 upfront")
                .forEach(text -> save(text, "2026-01-01T10:00:00Z"));

        assertEquals(List.of("Prefers café in SÃO Paulo"), texts(filtered("CAFE")));
        assertEquals(List.of("Prefers café in SÃO Paulo"), texts(filtered("são")));
        assertEquals(List.of("Pays 100% upfront"), texts(filtered("100%")));
        assertEquals(List.of("Uses snake_case names"), texts(filtered("e_c")));
        assertEquals(4, filtered("  ").total());
    }

    @Test
    void transcriptsAreListedOnlyWhenAskedFor() {
        store().store("A message", Map.of("source", "transcript"));
        store().store("A journal", Map.of("source", "episodic-consolidator"));

        assertEquals(List.of("A journal"), texts(store().list(FactQuery.first())));
        assertEquals(List.of("A message"), texts(store().list(new FactQuery(0, 10, null, "transcript"))));
        assertTrue(store().get(FactChunker.factId("A message")).isPresent());
    }

    @Test
    void aDeletedFactLeavesNothingBehind() {
        store().store(LONG_FACT, Map.of("source", "remember-tool"));
        save("Another fact", "2026-01-01T10:00:00Z");
        String id = FactChunker.factId(LONG_FACT);
        assertTrue(store().searchFacts("manual", 10, 0).size() > 2);

        assertTrue(store().delete(id));

        assertTrue(store().get(id).isEmpty());
        assertEquals(List.of("Another fact"), store().search("manual", 10, 0));
        assertEquals(1, store().indexStatus().total());
        assertFalse(store().delete(id));
        startAgain();
        assertEquals(List.of("Another fact"), texts(store().list(FactQuery.first())));
    }

    @Test
    void whateverPartOfAFactIsRecalledItsIdIsTheSame() {
        store().store(LONG_FACT, Map.of("source", "remember-tool"));
        String id = FactChunker.factId(LONG_FACT);

        List<TextSegment> parts = store().searchFacts("manual", 10, 0);

        assertEquals(2, parts.size());
        parts.forEach(part -> assertEquals(Optional.of(id), FactChunker.factIdOf(part)));
        assertEquals(Optional.of(id), FactChunker.factIdOf(store().newestFacts(1).getFirst()), "without the model");
    }

    @Test
    void aKeptFactIsListedAtOnceAndFoundAfterTheIndexRan() {
        save("Has a boat", "2026-01-01T10:00:00Z");
        wiremock.resetRequests();

        store().keep("  Lives by the sea\n", Map.of("source", "import", "origin", "external"));
        store().keep("Lives by the sea", Map.of("source", "remember-tool"));
        store().keep("Has a boat", Map.of("source", "import"));

        wiremock.verifyThat(0, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings"))
                .withRequestBody(WireMock.containing("by the sea")));
        FactPage page = store().list(FactQuery.first());
        assertEquals(2, page.total());
        assertEquals(List.of("import", "external"), page.facts().stream().filter(fact -> fact.text().equals("Lives by the sea"))
                .flatMap(fact -> Stream.of(fact.source(), fact.origin())).toList());
        assertEquals(1, store().indexStatus().unindexed());
        assertEquals(List.of("Has a boat"), store().search("where", 10, 0));

        assertEquals(1, store().indexMissing());

        assertEquals(2, store().search("where", 10, 0).size());
        assertEquals(new FactStore.IndexStatus(2, 2, 0, false, 0, null), store().indexStatus());
    }

    @Test
    void aFactWithoutItsVectorIsListedAndDeleted() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).atPriority(1)
                .willReturn(WireMock.badRequest()));
        store().store(LONG_FACT, Map.of("source", "remember-tool"));

        assertEquals(List.of(LONG_FACT), texts(store().list(FactQuery.first())));
        assertTrue(store().delete(FactChunker.factId(LONG_FACT)));
        assertEquals(0, store().indexStatus().total());
    }

    @Test
    void aCorrectedFactIsFoundAndItsEarlierTextIsNot() {
        store().store(LONG_FACT, Map.of("source", "semantic-extractor", "origin", "external", "session", "one",
                FactStore.STORED_AT, "2026-03-02T09:00:00Z", FactExpiry.KEY, "4102444800000"));
        Instant before = Instant.now();

        FactView corrected = assertInstanceOf(FactUpdate.Updated.class,
                store().update(FactChunker.factId(LONG_FACT), "  The manual is in room 12\n")).fact();

        assertEquals(FactChunker.factId("The manual is in room 12"), corrected.id());
        assertEquals("The manual is in room 12", corrected.text());
        assertEquals("semantic-extractor", corrected.source());
        assertEquals("owner", corrected.origin());
        assertNull(corrected.validUntil());
        assertFalse(corrected.savedAt().isBefore(before.truncatedTo(ChronoUnit.MILLIS)));
        assertEquals(corrected, store().get(corrected.id()).orElseThrow());
        assertTrue(store().get(FactChunker.factId(LONG_FACT)).isEmpty());
        assertEquals(List.of("The manual is in room 12"), store().search("manual", 10, 0));
        assertEquals("one", store().searchFacts("manual", 1, 0).getFirst().metadata().getString("session"));
        assertEquals(1, store().indexStatus().total());
        assertEquals(1, store().indexStatus().indexed());
        startAgain();
        assertEquals(List.of("The manual is in room 12"), texts(store().list(FactQuery.first())));
    }

    @Test
    void aCorrectionTheModelCannotReadChangesNothing() {
        save("Lives in Lisbon", "2026-01-01T10:00:00Z");
        FactPage before = store().list(FactQuery.first());
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).atPriority(1)
                .willReturn(WireMock.badRequest()));

        String id = FactChunker.factId("Lives in Lisbon");
        assertThrows(RuntimeException.class, () -> store().update(id, "Lives in Porto"));

        assertEquals(before, store().list(FactQuery.first()));
        assertEquals(new FactStore.IndexStatus(1, 1, 0, false, 0, null), store().indexStatus());
        startAgain();
        assertEquals(before, store().list(FactQuery.first()));
    }

    @Test
    void theSameTextOrOneThatIsStoredAlreadyIsNotWritten() {
        save("Lives in Lisbon", "2026-01-01T10:00:00Z");
        save("Lives in Porto", "2026-02-01T10:00:00Z");
        FactPage before = store().list(FactQuery.first());
        String id = FactChunker.factId("Lives in Lisbon");
        wiremock.resetRequests();

        assertEquals(new FactUpdate.Unchanged(store().get(id).orElseThrow()), store().update(id, " Lives in Lisbon "));
        assertEquals(new FactUpdate.Duplicate(FactChunker.factId("Lives in Porto")), store().update(id, "Lives in Porto"));
        assertEquals(new FactUpdate.NotFound(), store().update(FactChunker.factId("Never said"), "Lives in Rome"));

        assertEquals(before, store().list(FactQuery.first()));
        assertEquals(0, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings"))).size());
    }

    @Test
    void aFactWithoutItsVectorIsCorrected() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).atPriority(1)
                .willReturn(WireMock.badRequest()));
        store().store(LONG_FACT, Map.of("source", "remember-tool"));
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);

        assertInstanceOf(FactUpdate.Updated.class, store().update(FactChunker.factId(LONG_FACT), "The manual is lost"));

        assertEquals(new FactStore.IndexStatus(1, 1, 0, false, 0, null), store().indexStatus());
        assertEquals(List.of("The manual is lost"), store().search("manual", 10, 0));
    }

    /** What a restart does to the facts. */
    abstract void startAgain();

    private FactPage filtered(String text) {
        return store().list(new FactQuery(0, 10, text, null));
    }

    private void save(String text, String storedAt) {
        store().store(text, Map.of("source", "remember-tool", FactStore.STORED_AT, storedAt));
    }

    static List<String> texts(FactPage page) {
        return page.facts().stream().map(FactView::text).toList();
    }
}
