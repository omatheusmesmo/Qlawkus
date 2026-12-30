package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class SingleFactPgTest extends SingleFactContract {

    private static final String TEXT = "A dona da casa prefere café às três e meia";

    @Inject
    FactStore factStore;

    @Inject
    EmbeddingModel embeddingModel;

    @Override
    FactStore store() {
        return factStore;
    }

    @Override
    @AfterEach
    void clear() {
        factStore.purgeAll();
    }

    @Override
    void startAgain() {
    }

    @Test
    void theRowsOfEarlierReleasesHaveTheSameId() {
        row(TEXT, Map.of("source", "remember-tool"));
        row(TEXT, Map.of("source", "remember-tool", "factHash", "781e937d822e41a5e7601b89b493f046", "chunkIndex", "0",
                "factText", TEXT));
        row(TEXT + "\n", Map.of("source", "remember-tool", "factHash", FactChunker.factHash(TEXT + "\n"), "chunkIndex", "0",
                "factText", TEXT + "\n"));
        String id = FactChunker.factId(TEXT);

        assertEquals(List.of(id), factStore.list(FactQuery.first()).facts().stream().map(fact -> fact.id()).toList());
        assertTrue(factStore.get(id).isPresent());
        assertTrue(factStore.delete(id));
        assertEquals(0, factStore.indexStatus().total());
    }

    private void row(String text, Map<String, String> metadata) {
        factStore.embeddingStore().add(embeddingModel.embed(text).content(), TextSegment.from(text, Metadata.from(metadata)));
    }
}
