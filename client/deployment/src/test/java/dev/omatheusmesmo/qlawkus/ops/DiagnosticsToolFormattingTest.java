package dev.omatheusmesmo.qlawkus.ops;

import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.DEGRADED;
import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.OK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class DiagnosticsToolFormattingTest {

    @Test
    void putsDegradedLinesFirstWithVerbatimAction() {
        DiagnosticsContributor okFirst = () -> List.of(
                new DiagnosticLine("alpha", "state=ready", OK, null));
        DiagnosticsContributor degradedSecond = () -> List.of(
                new DiagnosticLine("zeta", "authorized=no", DEGRADED,
                        "Set QUARKUS_DATASOURCE_GOOGLE_AUTH_JDBC_URL and authorize again."));
        DiagnosticsTool isolated = new DiagnosticsTool(reportOf(okFirst, degradedSecond),
                TestRedactors.withNoConfiguredSecrets());

        String output = isolated.checkMyHealth();
        List<String> lines = output.lines().toList();

        assertEquals(2, lines.size(), output);
        assertTrue(lines.get(0).startsWith("zeta | DEGRADED | authorized=no | "), lines.get(0));
        assertTrue(lines.get(0).contains("Set QUARKUS_DATASOURCE_GOOGLE_AUTH_JDBC_URL and authorize again."),
                lines.get(0));
        assertEquals("alpha | OK | state=ready", lines.get(1));
    }

    @Test
    void reportsAThrowingContributorAsUnknownDegraded() {
        DiagnosticsContributor broken = new DiagnosticsContributor() {
            @Override
            public List<DiagnosticLine> lines() {
                throw new IllegalStateException("planted secret-free failure");
            }
        };
        DiagnosticsTool isolated = new DiagnosticsTool(reportOf(broken), TestRedactors.withNoConfiguredSecrets());

        String output = isolated.checkMyHealth();

        assertTrue(output.contains("DEGRADED | unknown (IllegalStateException)"), output);
    }

    @Test
    void neverExposesAConfiguredSecretValue() {
        // thrillhousebot:allow-secret synthetic canary value used only in this redaction test
        String fakeSecret = "super-secret-health-token-998877";
        SecretRedactor redactor = TestRedactors.withSecrets(Map.of("FAKE_HEALTH_SECRET", fakeSecret));
        DiagnosticsContributor leaking = () -> List.of(
                new DiagnosticLine("custom", "key=" + fakeSecret, DEGRADED, "Rotate " + fakeSecret));
        DiagnosticsTool isolated = new DiagnosticsTool(reportOf(leaking), redactor);

        String output = isolated.checkMyHealth();

        assertFalse(output.contains(fakeSecret), output);
        assertTrue(output.contains("[redacted]"), output);
    }

    @SuppressWarnings("unchecked")
    private static StartupReport reportOf(DiagnosticsContributor... contributors) {
        Instance<DiagnosticsContributor> instance = mock(Instance.class);
        when(instance.iterator()).thenAnswer(ignored -> List.of(contributors).iterator());
        return new StartupReport(instance, new StartupWork());
    }
}
