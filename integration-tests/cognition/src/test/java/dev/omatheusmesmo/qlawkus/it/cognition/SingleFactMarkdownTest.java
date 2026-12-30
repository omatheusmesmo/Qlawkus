package dev.omatheusmesmo.qlawkus.it.cognition;

import java.nio.file.Path;

import jakarta.inject.Inject;

import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.json.JsonMapper;

@QuarkusTest
@ConnectWireMock
class SingleFactMarkdownTest extends SingleFactContract {

    @Inject
    EmbeddingModel embeddingModel;

    @TempDir
    Path root;

    private MarkdownFactStore store;

    @Override
    FactStore store() {
        return store;
    }

    @Override
    void clear() {
        store = new MarkdownFactStore(root.toString(), embeddingModel, JsonMapper.builder().build());
        store.load();
    }

    @Override
    void startAgain() {
        clear();
    }
}
