package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.json.JsonMapper;

/**
 * Facts saved by releases up to 0.11.2 carry the MD5 of their text in the file name and in the table. They stay as
 * they are, so an upgrade neither copies them nor loses them, and the previous release still finds them.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(HybridNearDuplicatePurgeTest.HybridBackend.class)
class EarlierFactIdHybridTest {

    private static final String FACT = "A dona da casa prefere café às três e meia";
    private static final String EARLIER_ID = "781e937d822e41a5e7601b89b493f046";
    private static final String OTHER_FACT = "A dona da casa prefere chá às cinco";
    private static final String OTHER_EARLIER_ID = "dda723889019df925207a193b4bda7b0";
    private static final Map<String, String> REMEMBERED = Map.of("source", "remember-tool");

    WireMock wiremock;

    @Inject
    FactStore factStore;

    @Inject
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingRepository repository;

    @Inject
    CognitionReconciler reconciler;

    @Inject
    AgentConfig config;

    @BeforeEach
    void setup() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        QuarkusTransaction.requiringNew().run(factStore::purgeAll);
    }

    @AfterEach
    void cleanup() {
        QuarkusTransaction.requiringNew().run(factStore::purgeAll);
    }

    @Test
    void aFactInBothPlacesStaysAsItIs() throws IOException {
        files().write(EARLIER_ID, FACT, REMEMBERED);
        earlierRow();

        assertEquals(new CognitionReconciler.Stats(0, 0), reconciler.reconcileAll());
        assertEquals(new CognitionReconciler.Stats(0, 0), reconciler.reconcileAll());
        factStore.store(FACT, Map.of("source", "remember-tool"));

        assertEquals(List.of(EARLIER_ID + ".md"), factFiles());
        assertEquals(1, repository.counts().total());
    }

    @Test
    void aRowWithoutItsFileGetsItBackUnderTheNameItHad() throws IOException {
        earlierRow();

        assertEquals(1, reconciler.reconcileAll().toFiles());

        assertEquals(List.of(EARLIER_ID + ".md"), factFiles());
    }

    @Test
    void aMirroredFileLeavesWithItsRowAndDoesNotComeBack() throws IOException {
        files().write(EARLIER_ID, FACT, REMEMBERED);
        files().write(OTHER_EARLIER_ID, OTHER_FACT, REMEMBERED);
        QlawkusWireMockStubs.registerOpenAiBatchEmbeddings(wiremock, 2);
        assertEquals(new CognitionReconciler.Stats(2, 0), reconciler.reconcileAll());
        assertEquals(new CognitionReconciler.Stats(0, 0), reconciler.reconcileAll());

        assertEquals(1, factStore.purgeNearDuplicates(0.03, (kept, candidate) -> true));
        String survivor = factStore.listFactTexts(10).getFirst();
        reconciler.reconcileAll();

        assertEquals(List.of(survivor), factStore.listFactTexts(10));
        assertEquals(List.of((survivor.equals(FACT) ? EARLIER_ID : OTHER_EARLIER_ID) + ".md"), factFiles());
    }

    @Test
    void theLookupKnowsBothNamesOfAFact() {
        earlierRow();
        assertTrue(repository.existsByContent(FACT));

        factStore.store(OTHER_FACT, Map.of("source", "remember-tool"));
        assertTrue(repository.existsByContent(OTHER_FACT));
        assertEquals(2, repository.counts().total());
    }

    private void earlierRow() {
        Embedding embedding = embeddingModel.embed(FACT).content();
        factStore.embeddingStore().add(embedding, TextSegment.from(FACT, Metadata.from(Map.of(
                "source", "remember-tool", "factHash", EARLIER_ID, "chunkIndex", "0", "chunkCount", "1", "factText", FACT))));
    }

    private MarkdownFactFiles files() {
        return new MarkdownFactFiles(Path.of(config.facts().root()), JsonMapper.builder().build());
    }

    private List<String> factFiles() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(config.facts().root()))) {
            return files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".md")).sorted().toList();
        }
    }
}
