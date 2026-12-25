package dev.omatheusmesmo.qlawkus.heartbeat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;

class HeartbeatDiagnosticsTest {

    @Test
    void anEnabledHeartbeatNamesItsIntervalAndIsOk() {
        DiagnosticLine line = HeartbeatDiagnostics.line(new HeartbeatSettings(true, 30, "check", "telegram"));

        assertEquals("heartbeat", line.subsystem());
        assertEquals("enabled=true every=30m", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
        assertNull(line.action());
    }

    @Test
    void aDisabledHeartbeatIsOkAndSaysSo() {
        DiagnosticLine line = HeartbeatDiagnostics.line(new HeartbeatSettings(false, 90, null, null));

        assertEquals("enabled=false every=90m", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
    }
}
