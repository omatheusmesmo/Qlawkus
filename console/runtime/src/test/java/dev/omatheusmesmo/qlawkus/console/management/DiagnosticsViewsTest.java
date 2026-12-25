package dev.omatheusmesmo.qlawkus.console.management;

import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.DEGRADED;
import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.OK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;

class DiagnosticsViewsTest {

    @Test
    void degradedRowsSortFirstAndCarrySafeInternalLinks() {
        DiagnosticsSnapshot snapshot = DiagnosticsViews.from(List.of(
                new DiagnosticLine("core", "version=1", OK, null),
                new DiagnosticLine("zeta", "missing=var", DEGRADED, "Set QLAWKUS_TEST_KEY in config."),
                new DiagnosticLine("alpha", "authorized=no", DEGRADED,
                        "Authorize it from the console or with startGoogleAuthorization."),
                new DiagnosticLine("memory", "facts=10 indexed=9 unindexed=1", DEGRADED,
                        "Run POST /api/admin/cognition/reconcile to rebuild.")));

        assertEquals(3, snapshot.degradedCount());
        assertEquals(4, snapshot.totalCount());
        assertEquals(List.of("alpha", "memory", "zeta", "core"),
                snapshot.rows().stream().map(DiagnosticRow::subsystem).toList());

        DiagnosticRow alpha = snapshot.rows().get(0);
        assertTrue(alpha.degraded());
        assertEquals("Degraded", alpha.state());
        assertEquals("/console/setup", alpha.actionHref());
        assertEquals("Open setup", alpha.actionLabel());

        DiagnosticRow memory = snapshot.rows().get(1);
        assertEquals("/console/cognition", memory.actionHref());
        assertEquals("Open cognition", memory.actionLabel());

        DiagnosticRow zeta = snapshot.rows().get(2);
        assertEquals("/console/config", zeta.actionHref());
        assertEquals("Open config", zeta.actionLabel());

        DiagnosticRow core = snapshot.rows().get(3);
        assertFalse(core.degraded());
        assertEquals("OK", core.state());
        assertNull(core.action());
        assertNull(core.actionHref());
    }

    @Test
    void explicitConsolePathEndsBeforeSentencePunctuation() {
        DiagnosticsSnapshot snapshot = DiagnosticsViews.from(List.of(
                new DiagnosticLine("a-semicolon", "state=off", DEGRADED, "Check /console/config; then retry."),
                new DiagnosticLine("b-colon", "state=off", DEGRADED, "See /console/mcp: the server list."),
                new DiagnosticLine("c-question", "state=off", DEGRADED, "Is it on /console/schedule?")));

        assertEquals("/console/config", snapshot.rows().get(0).actionHref());
        assertEquals("/console/mcp", snapshot.rows().get(1).actionHref());
        assertEquals("/console/schedule", snapshot.rows().get(2).actionHref());
    }

    @Test
    void emptyAndNullListsReturnZeroCountsAndUnknownActionHasNoLink() {
        assertEquals(0, DiagnosticsViews.from(null).totalCount());
        assertEquals(0, DiagnosticsViews.from(List.of()).degradedCount());

        DiagnosticsSnapshot snapshot = DiagnosticsViews.from(List.of(
                new DiagnosticLine("custom", "state=broken", DEGRADED, "Check external server at https://example.com."),
                new DiagnosticLine("externalPath", "state=broken", DEGRADED,
                        "Check https://example.com/console/config externally."),
                new DiagnosticLine("mcp", "state=down", DEGRADED, "Inspect connection status on /console/mcp."),
                new DiagnosticLine("unknownPath", "state=broken", DEGRADED, "Open /console/nope to inspect.")));
        assertNull(snapshot.rows().get(0).actionHref());
        assertNull(snapshot.rows().get(0).actionLabel());
        assertNull(snapshot.rows().get(1).actionHref());
        assertEquals("/console/mcp", snapshot.rows().get(2).actionHref());
        assertEquals("Open mcp", snapshot.rows().get(2).actionLabel());
        assertNull(snapshot.rows().get(3).actionHref());
    }
}
