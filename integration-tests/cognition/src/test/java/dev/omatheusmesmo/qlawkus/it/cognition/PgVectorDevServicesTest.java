package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgVectorDevServicesTest {

    @Inject
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingStore<?> embeddingStore;

    @Test
    void embeddingModel_isInjected() {
        assertNotNull(embeddingModel);
    }

    @Test
    void embeddingStore_isInjected() {
        assertNotNull(embeddingStore);
    }

    @Test
    void embeddingModel_generatesVector() {
        Embedding embedding = embeddingModel.embed("hello").content();

        assertNotNull(embedding);
        assertNotNull(embedding.vector());
    }
}
