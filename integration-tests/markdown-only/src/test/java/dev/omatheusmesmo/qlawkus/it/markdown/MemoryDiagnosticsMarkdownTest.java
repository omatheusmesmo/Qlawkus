package dev.omatheusmesmo.qlawkus.it.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.MemoryDiagnostics;
import dev.omatheusmesmo.qlawkus.ops.StartupReport;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactStore;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.json.JsonMapper;

@QuarkusTest
class MemoryDiagnosticsMarkdownTest {

    @Inject
    StartupReport startupReport;

    @TempDir
    Path factsRoot;

    @Test
    void startupReportIncludesMemoryLine() {
        DiagnosticLine memory = startupReport.collect().stream()
                .filter(line -> "memory".equals(line.subsystem()))
                .findFirst()
                .orElseThrow();

        assertEquals(DiagnosticLine.Severity.OK, memory.severity());
        assertTrue(memory.summary().startsWith("facts="), memory.summary());
    }

    @Test
    void markdownFactStoreReportsUnindexedRefusedFactWithoutLeakingText() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.embed(anyString())).thenAnswer(call -> {
            String text = call.getArgument(0);
            if (text.contains("sensitive-refused-fact")) {
                throw new InvalidRequestException(new HttpException(422, "input rejected by screening"));
            }
            return Response.from(Embedding.from(new float[] { 1.0f, 0.0f, 0.0f, 0.0f }));
        });
        MarkdownFactStore store = new MarkdownFactStore(factsRoot.toString(), model, JsonMapper.builder().build());
        store.load();

        store.store("the owner enjoys green tea", Map.of("source", "remember-tool"));
        store.store("sensitive-refused-fact payload", Map.of("source", "remember-tool"));

        MarkdownFactStore reloaded = new MarkdownFactStore(factsRoot.toString(), model, JsonMapper.builder().build());
        reloaded.load();
        DiagnosticLine starting = new MemoryDiagnostics(reloaded, AgentMeters.disabled()).lines().getFirst();
        assertEquals(DiagnosticLine.Severity.OK, starting.severity());
        assertEquals("facts=2 indexed=1 indexing=1", starting.summary());

        reloaded.indexMissing();
        DiagnosticLine line = new MemoryDiagnostics(reloaded, AgentMeters.disabled()).lines().getFirst();

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertTrue(line.summary().contains("facts=2 indexed=1 unindexed=1 refused=1"), line.summary());
        assertTrue(line.summary().contains("InvalidRequestException, HTTP 422"), line.summary());
        assertTrue(line.action().contains("POST /api/admin/cognition/reconcile"), line.action());
        assertFalse(line.summary().contains("sensitive-refused-fact"), line.summary());
        assertFalse(line.summary().contains("green tea"), line.summary());

        reloaded.purgeBySource("remember-tool");
        DiagnosticLine cleared = new MemoryDiagnostics(reloaded, AgentMeters.disabled()).lines().getFirst();
        assertEquals(DiagnosticLine.Severity.OK, cleared.severity());
        assertEquals("facts=0 indexed=0", cleared.summary());
    }
}
