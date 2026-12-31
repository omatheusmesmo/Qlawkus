package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;

class GoogleApiDiagnosticsTest {

    /** The tool answers with text, so without the report a failed call would count as one that worked. */
    @Test
    void aProblemAnsweredAsTextIsReportedAsAnError() {
        try (ToolCallOutcome call = ToolCallOutcome.open()) {
            assertTrue(GoogleApiDiagnostics.diagnose("list events", new IllegalStateException("timed out"))
                    .contains("list events"));
            assertEquals(Optional.of(ToolOutcome.ERROR), call.reported());
        }
    }
}
