package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.MemoryDiagnostics;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingBackfill;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class MemoryDiagnosticsPgTest {

    @InjectMock
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingBackfill backfill;

    @Inject
    MemoryDiagnostics diagnostics;

    @Inject
    DataSource dataSource;

    @Inject
    EmbeddingRepository embeddingRepository;

    @ConfigProperty(name = "quarkus.langchain4j.pgvector.dimension")
    int dimension;

    @AfterEach
    @Transactional
    void cleanup() {
        embeddingRepository.deleteAll();
    }

    @Test
    void reportsDegradedForNullVectorsAndReturnsOkAfterBackfill() throws SQLException {
        insertWithoutVector("the owner keeps bees on the roof");
        insertWithoutVector("the owner prefers dark theme");

        DiagnosticLine before = diagnostics.lines().getFirst();
        assertEquals(DiagnosticLine.Severity.DEGRADED, before.severity());
        assertEquals("facts=2 indexed=0 unindexed=2", before.summary());
        assertTrue(before.action().contains("POST /api/admin/cognition/reconcile"), before.action());

        when(embeddingModel.embedAll(anyList())).thenAnswer(call -> {
            List<TextSegment> segments = call.getArgument(0);
            return Response.from(Collections.nCopies(segments.size(), Embedding.from(new float[dimension])));
        });
        assertEquals(2, backfill.reembedMissing());

        DiagnosticLine after = diagnostics.lines().getFirst();
        assertEquals(DiagnosticLine.Severity.OK, after.severity());
        assertEquals("facts=2 indexed=2", after.summary());
        assertNull(after.action());
    }

    @Test
    void reportsOkWithIndexingCountWhileBackfillIsRunning() throws Exception {
        insertWithoutVector("pending vector during rebuild");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(embeddingModel.embedAll(anyList())).thenAnswer(call -> {
            entered.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            List<TextSegment> segments = call.getArgument(0);
            return Response.from(Collections.nCopies(segments.size(), Embedding.from(new float[dimension])));
        });

        Thread worker = Thread.ofVirtual().start(backfill::reembedMissing);
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            DiagnosticLine during = diagnostics.lines().getFirst();
            assertEquals(DiagnosticLine.Severity.OK, during.severity());
            assertEquals("facts=1 indexed=0 indexing=1", during.summary());
            assertNull(during.action());
        } finally {
            release.countDown();
            worker.join(TimeUnit.SECONDS.toMillis(10));
        }

        DiagnosticLine after = diagnostics.lines().getFirst();
        assertEquals(DiagnosticLine.Severity.OK, after.severity());
        assertEquals("facts=1 indexed=1", after.summary());
    }

    @Test
    void refusedRowsReportDegradedWithCauseCountAndNeverFactText() throws SQLException {
        insertWithoutVector("sensitive-pg-fact keeps bees");
        insertWithoutVector("ordinary fact for retrieval");
        when(embeddingModel.embedAll(anyList())).thenAnswer(call -> {
            List<TextSegment> segments = call.getArgument(0);
            if (segments.stream().anyMatch(segment -> segment.text().contains("sensitive-pg-fact"))) {
                throw new InvalidRequestException(new HttpException(422, "input rejected by content safety screening"));
            }
            return Response.from(Collections.nCopies(segments.size(), Embedding.from(new float[dimension])));
        });

        assertEquals(1, backfill.reembedMissing());

        DiagnosticLine line = diagnostics.lines().getFirst();
        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertTrue(line.summary().contains("facts=2 indexed=1 unindexed=1 refused=1"), line.summary());
        assertTrue(line.summary().contains("InvalidRequestException, HTTP 422"), line.summary());
        assertTrue(line.action().contains("POST /api/admin/cognition/reconcile"), line.action());
        assertFalse(line.summary().contains("sensitive-pg-fact"), line.summary());
        assertFalse(line.summary().contains("keeps bees"), line.summary());
    }

    private void insertWithoutVector(String text) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement("INSERT INTO embeddings"
                        + " (embedding_id, embedding, text, metadata) VALUES (?, NULL, ?, ?::jsonb)")) {
            statement.setObject(1, id);
            statement.setString(2, text);
            statement.setString(3, "{\"source\":\"remember-tool\",\"factHash\":\"" + id + "\"}");
            statement.executeUpdate();
        }
    }
}
