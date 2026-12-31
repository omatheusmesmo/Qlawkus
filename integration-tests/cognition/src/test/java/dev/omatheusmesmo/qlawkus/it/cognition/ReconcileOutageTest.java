package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingBackfill;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository.EmbeddingCounts;
import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler;
import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler.Direction;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.json.JsonMapper;

/**
 * Facts that are only on disk reach the table while the embedding model is down, and get their vectors when it is back.
 */
@QuarkusTest
class ReconcileOutageTest {

    private static final int FACTS = 5;
    private static final String LONG_FACT = "The owner keeps bees on the roof. ".repeat(100).strip();

    @InjectMock
    EmbeddingModel embeddingModel;

    @Inject
    CognitionReconciler reconciler;

    @Inject
    EmbeddingRepository rows;

    @Inject
    EmbeddingBackfill backfill;

    @Inject
    DataSource dataSource;

    @Inject
    FactStore factStore;

    @Inject
    AgentConfig config;

    @ConfigProperty(name = "quarkus.langchain4j.pgvector.dimension")
    int dimension;

    private MarkdownFactFiles files;

    @BeforeEach
    void factsOnDiskOnly() {
        files = new MarkdownFactFiles(Path.of(config.facts().root()), JsonMapper.builder().build());
        clear();
        for (int i = 1; i < FACTS; i++) {
            write("The owner planted tree number " + i);
        }
        write(LONG_FACT);
    }

    @AfterEach
    void clear() {
        rows.deleteAll();
        files.loadAll().forEach(fact -> files.delete(fact.id()));
    }

    @Test
    void everyFactIsCopiedWhileTheModelIsDownWithoutAskingItOncePerFact() {
        modelIsDown();

        reconciler.reconcile(Direction.FILES_TO_PG);

        long copied = rows.counts().total();
        assertEquals(FACTS, factStore.newestFacts(100).size());
        assertTrue(factStore.newestFacts(100).stream().anyMatch(fact -> fact.text().equals(LONG_FACT)));
        assertEquals(0, rows.counts().indexed());
        reconciler.reconcile(Direction.FILES_TO_PG);
        assertEquals(copied, rows.counts().total(), "a second reconcile copies nothing");
        verify(embeddingModel, never()).embed(anyString());
        verify(embeddingModel, atMost(2)).embedAll(anyList());
    }

    @Test
    void theVectorsAreComputedWhenTheModelIsBack() {
        modelIsDown();
        reconciler.reconcile(Direction.FILES_TO_PG);
        reset(embeddingModel);
        modelAnswers();

        long embedded = factStore.indexMissing();

        EmbeddingCounts counts = rows.counts();
        assertTrue(counts.total() > FACTS, "the long fact takes several rows");
        assertEquals(counts.total(), embedded);
        assertEquals(0, counts.unindexed());
    }

    @Test
    void withAWorkingModelTheVectorsAreThereWhenTheReconcileEnds() {
        modelAnswers();

        reconciler.reconcile(Direction.FILES_TO_PG);

        assertEquals(FACTS, factStore.newestFacts(100).size());
        assertEquals(0, rows.counts().unindexed());
        assertEquals(0, factStore.indexMissing());
    }

    @Test
    void aFactWaitsWhileAnyOfItsVectorsIsMissing() throws SQLException {
        modelAnswers();
        reconciler.reconcile(Direction.FILES_TO_PG);
        clearTheVectorOfALaterSegment();
        assertEquals(List.of(), factStore.waitingFacts(100), "nothing is known to be missing, so the table is not asked");

        reset(embeddingModel);
        modelIsDown();
        backfill.embedWritten();
        assertEquals(List.of(LONG_FACT), factStore.waitingFacts(100).stream().map(TextSegment::text).toList());

        reset(embeddingModel);
        modelAnswers();
        factStore.indexMissing();
        assertEquals(List.of(), factStore.waitingFacts(100));
    }

    private void clearTheVectorOfALaterSegment() throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            assertEquals(1, statement.executeUpdate(
                    "UPDATE embeddings SET embedding = NULL WHERE metadata->>'chunkIndex' = '1'"));
        }
    }

    private void write(String text) {
        files.write(FactChunker.factHash(text), text, Map.of("source", "remember-tool"));
    }

    private void modelIsDown() {
        InvalidRequestException degraded = new InvalidRequestException(new HttpException(400, "DEGRADED"));
        when(embeddingModel.embed(anyString())).thenThrow(degraded);
        when(embeddingModel.embedAll(anyList())).thenThrow(degraded);
    }

    private void modelAnswers() {
        Embedding vector = Embedding.from(Collections.nCopies(dimension, 0.5f));
        when(embeddingModel.embed(anyString())).thenReturn(Response.from(vector));
        when(embeddingModel.embedAll(anyList())).thenAnswer(call -> {
            List<TextSegment> segments = call.getArgument(0);
            return Response.from(Collections.nCopies(segments.size(), vector));
        });
    }
}
