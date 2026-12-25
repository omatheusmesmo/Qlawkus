package dev.omatheusmesmo.qlawkus.ops;

import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.DEGRADED;
import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.OK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class MemoryDiagnosticsTest {

    @Test
    void reportsOkWhenAllFactsAreIndexed() {
        FactStore store = mock(FactStore.class);
        when(store.indexStatus()).thenReturn(new FactStore.IndexStatus(12, 12, 0, false, 0, null));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MemoryDiagnostics diagnostics = new MemoryDiagnostics(store, new AgentMeters(registry));
        diagnostics.registerGauge();

        DiagnosticLine line = diagnostics.lines().getFirst();

        assertEquals("memory", line.subsystem());
        assertEquals(OK, line.severity());
        assertEquals("facts=12 indexed=12", line.summary());
        assertNull(line.action());
        assertEquals(0.0, registry.get(AgentMeters.MEMORY_FACTS_UNINDEXED).gauge().value());
    }

    @Test
    void reportsOkWithIndexingCountWhileRebuildIsRunning() {
        FactStore store = mock(FactStore.class);
        when(store.indexStatus()).thenReturn(new FactStore.IndexStatus(100, 40, 60, true, 0, null));
        MemoryDiagnostics diagnostics = new MemoryDiagnostics(store, AgentMeters.disabled());

        DiagnosticLine line = diagnostics.lines().getFirst();

        assertEquals(OK, line.severity());
        assertEquals("facts=100 indexed=40 indexing=60", line.summary());
        assertNull(line.action());
    }

    @Test
    void reportsDegradedWithCauseActionAndGaugeWhenVectorsAreMissing() {
        FactStore store = mock(FactStore.class);
        when(store.indexStatus()).thenReturn(
                new FactStore.IndexStatus(50, 47, 3, false, 2, "InvalidRequestException, HTTP 422"));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MemoryDiagnostics diagnostics = new MemoryDiagnostics(store, new AgentMeters(registry));
        diagnostics.registerGauge();

        DiagnosticLine line = diagnostics.lines().getFirst();

        assertEquals(DEGRADED, line.severity());
        assertEquals("facts=50 indexed=47 unindexed=3 refused=2 (InvalidRequestException, HTTP 422)",
                line.summary());
        assertTrue(line.action().contains("POST /api/admin/cognition/reconcile"), line.action());
        assertFalse(line.summary().contains("secret"));
        assertEquals(3.0, registry.get(AgentMeters.MEMORY_FACTS_UNINDEXED).gauge().value());
    }

    @Test
    void nullIndexStatusIsTreatedAsEmptyAndGaugeReturnsNanWhenStoreThrows() {
        FactStore store = mock(FactStore.class);
        when(store.indexStatus()).thenReturn(null).thenThrow(new IllegalStateException("db down"));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MemoryDiagnostics diagnostics = new MemoryDiagnostics(store, new AgentMeters(registry));
        diagnostics.registerGauge();

        DiagnosticLine line = diagnostics.lines().getFirst();

        assertEquals(OK, line.severity());
        assertEquals("facts=0 indexed=0", line.summary());
        assertTrue(Double.isNaN(registry.get(AgentMeters.MEMORY_FACTS_UNINDEXED).gauge().value()));
    }
}
