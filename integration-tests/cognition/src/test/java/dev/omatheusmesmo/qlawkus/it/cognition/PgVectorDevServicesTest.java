package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class PgVectorDevServicesTest {

    WireMock wiremock;

    @Inject
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingStore<?> embeddingStore;

    @BeforeEach
    void stubTheModel() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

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
