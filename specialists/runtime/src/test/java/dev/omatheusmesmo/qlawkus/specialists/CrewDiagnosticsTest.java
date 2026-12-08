package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;

class CrewDiagnosticsTest {

    @Test
    void theSpecialistAndActiveCountsAreOkAndNamesNothingElse() {
        DiagnosticLine line = CrewDiagnostics.line(3, 1);

        assertEquals("crews", line.subsystem());
        assertEquals("specialists=3 active=1", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
        assertNull(line.action());
    }

    @Test
    void anEmptyCatalogWithNoRunningCrewIsStillOk() {
        DiagnosticLine line = CrewDiagnostics.line(0, 0);

        assertEquals("specialists=0 active=0", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
    }
}
