package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class PgFactStoreTest {

    WireMock wiremock;

    @Inject
    FactStore factStore;

    @Inject
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingStore<TextSegment> embeddingStore;

    @Inject
    EmbeddingRepository embeddingRepository;

    @ConfigProperty(name = "quarkus.langchain4j.pgvector.dimension")
    int dimension;

    @AfterEach
    @Transactional
    void cleanup() {
        embeddingRepository.deleteAll();
    }

    @BeforeEach
    void stubTheModel() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

    @Test
    void searchRelevantFacts_returnsMatchingFacts() {
        Metadata metadata = new Metadata();
        metadata.put("source", "semantic-extractor");
        TextSegment segment = TextSegment.from("User prefers dark theme in IDE", metadata);
        Embedding embedding = embeddingModel.embed(segment).content();
        embeddingStore.add(embedding, segment);

        List<String> facts = factStore.search("IDE theme preference", 5, 0.75);

        assertFalse(facts.isEmpty());
        assertTrue(facts.stream().anyMatch(f -> f.toLowerCase().contains("dark theme")));
    }

    @Test
    void aFactSavedDuringAnOutageIsKeptWholeAndIndexedOnceTheModelIsBack() {
        String fact = "User's dentist is in room 34. " + "The building has two entrances. ".repeat(50).strip();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).atPriority(1)
                .willReturn(WireMock.badRequest().withBody("{\"detail\":\"DEGRADED function cannot be invoked\"}")));

        factStore.store(fact, Map.of("source", "remember-tool", FactStore.STORED_AT, "2026-03-02T09:00:00Z",
                FactOrigin.KEY, "external"));
        factStore.store(fact, Map.of("source", "remember-tool"));

        assertEquals(2, factStore.indexStatus().unindexed(), "the two segments of one fact");
        TextSegment kept = factStore.newestFacts(5).getFirst();
        assertEquals(fact, kept.text());
        assertEquals("2026-03-02T09:00:00Z", kept.metadata().getString(FactStore.STORED_AT));
        assertEquals("external", kept.metadata().getString(FactOrigin.KEY));
        assertThrows(RuntimeException.class, factStore::indexMissing);

        stubTheModel();
        answerWithTwoVectors();
        assertEquals(2, factStore.indexMissing());
        stubTheModel();
        assertEquals(0, factStore.indexStatus().unindexed());
        assertTrue(factStore.search("dentist", 5, 0.75).stream().anyMatch(text -> text.contains("room 34")));
        assertEquals(0, factStore.indexMissing());
    }

    @Test
    void searchRelevantFacts_returnsMultipleFacts() {
        Metadata metadata = new Metadata();
        metadata.put("source", "semantic-extractor");

        TextSegment seg1 = TextSegment.from("User codes in Rust programming language", metadata);
        embeddingStore.add(embeddingModel.embed(seg1).content(), seg1);

        TextSegment seg2 = TextSegment.from("User works with Kubernetes and Docker", metadata);
        embeddingStore.add(embeddingModel.embed(seg2).content(), seg2);

        List<String> facts = factStore.search("programming and infrastructure tools", 10, 0.75);

        assertFalse(facts.isEmpty());
    }

    /** The shared stub answers one vector whatever the batch, and this fact has two segments. */
    private void answerWithTwoVectors() {
        String vector = Collections.nCopies(dimension, "0.1").toString();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).atPriority(1)
                .willReturn(WireMock.okJson("""
                        {"object":"list","model":"mock","usage":{"prompt_tokens":1,"total_tokens":1},
                         "data":[{"object":"embedding","index":0,"embedding":%1$s},
                                 {"object":"embedding","index":1,"embedding":%1$s}]}""".formatted(vector))));
    }
}
