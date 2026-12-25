package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class EmbeddingDedupTest {

    WireMock wiremock;

    @Inject
    FactStore factStore;

    @Inject
    EmbeddingRepository embeddingRepository;

    @AfterEach
    @Transactional
    void cleanup() {
        embeddingRepository.deleteAll();
    }

    @BeforeEach
    void stubTheModel() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

    @Test
    void store_sameTextTwice_onlyOneEmbedding() {
        String text = "User prefers dark theme in IDE";
        Map<String, Object> metadata = Map.of("source", "dedup-test");

        factStore.store(text, metadata);
        factStore.store(text, metadata);

        long count = embeddingRepository.countBySource("dedup-test");
        assertTrue(count <= 1, "Duplicate text should result in at most one embedding, got " + count);
    }

    @Test
    void store_differentTexts_bothStored() {
        Map<String, Object> metadata = Map.of("source", "dedup-test");

        factStore.store("User prefers dark theme", metadata);
        factStore.store("User prefers light theme", metadata);

        long count = embeddingRepository.countBySource("dedup-test");
        assertTrue(count >= 2, "Different texts should both be stored, got " + count);
    }

    @Test
    void existsByContent_returnsTrueAfterStore() {
        String text = "Dedup hash verification test";
        Map<String, Object> metadata = Map.of("source", "dedup-test");

        factStore.store(text, metadata);

        assertTrue(embeddingRepository.existsByContent(text));
    }

    @Test
    void existsByContent_returnsFalseForUnknown() {
        assertFalse(embeddingRepository.existsByContent("this text was never stored"));
    }
}
