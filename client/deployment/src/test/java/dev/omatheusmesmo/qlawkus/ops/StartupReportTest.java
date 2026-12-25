package dev.omatheusmesmo.qlawkus.ops;

import static dev.omatheusmesmo.qlawkus.ops.DiagnosticLine.Severity.DEGRADED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class StartupReportTest {

    @Inject
    StartupReport report;

    @Test
    void collectsEveryContributorAndOrdersTheLinesBySubsystem() {
        List<DiagnosticLine> lines = report.collect();

        List<String> subsystems = lines.stream().map(DiagnosticLine::subsystem).toList();
        assertTrue(subsystems.contains("core"));
        assertTrue(subsystems.contains("fixture"));
        assertTrue(subsystems.contains("ThrowingFixture"));
        List<String> sorted = subsystems.stream().sorted().toList();
        assertEquals(sorted, subsystems);
    }

    @Test
    void theCoreLineCarriesVersionAndProfileOnly() {
        DiagnosticLine core = line("core");

        assertTrue(core.summary().startsWith("version="), core.summary());
        assertTrue(core.summary().contains(" profile=test"), core.summary());
        assertEquals(DiagnosticLine.Severity.OK, core.severity());
        assertNull(core.action());
    }

    @Test
    void theStorageLineNamesTheCognitionBackend() {
        assertEquals("backend=markdown", line("storage").summary());
    }

    @Test
    void aDegradedLineKeepsItsActionForTheWarning() {
        DiagnosticLine fixture = line("fixture");

        assertEquals(DEGRADED, fixture.severity());
        assertEquals("datasource=off", fixture.summary());
        assertEquals("Set the fixture datasource.", fixture.action());
    }

    @Test
    void aThrowingContributorBecomesAnUnknownDegradedLineAndDoesNotStopTheReport() {
        DiagnosticLine broken = line("ThrowingFixture");

        assertEquals(DEGRADED, broken.severity());
        assertEquals("unknown (IllegalStateException)", broken.summary());
        assertNull(broken.action());
    }

    @Test
    void theBlockStartsWithTheReadyHeadingAndPadsTheSubsystemColumn() {
        String block = StartupReport.block(List.of(
                new DiagnosticLine("core", "version=1 profile=prod", DiagnosticLine.Severity.OK, null),
                new DiagnosticLine("google", "vault=memory", DEGRADED, "act")));

        assertEquals("Qlawkus ready\n  core             version=1 profile=prod\n  google           vault=memory", block);
    }

    @Test
    void theWarningOmitsTheActionWhenThereIsNone() {
        assertEquals("google: vault=memory", StartupReport.warning(
                new DiagnosticLine("google", "vault=memory", DEGRADED, null)));
        assertEquals("google: vault=memory. act", StartupReport.warning(
                new DiagnosticLine("google", "vault=memory", DEGRADED, "act")));
    }

    private DiagnosticLine line(String subsystem) {
        DiagnosticLine found = report.collect().stream()
                .filter(line -> line.subsystem().equals(subsystem))
                .findFirst()
                .orElse(null);
        assertNotNull(found, "no line for " + subsystem);
        return found;
    }

    @ApplicationScoped
    public static class DegradedFixture implements DiagnosticsContributor {

        @Override
        public List<DiagnosticLine> lines() {
            return List.of(new DiagnosticLine("fixture", "datasource=off", DEGRADED, "Set the fixture datasource."));
        }
    }

    @ApplicationScoped
    public static class ThrowingFixture implements DiagnosticsContributor {

        @Override
        public List<DiagnosticLine> lines() {
            throw new IllegalStateException("planted");
        }
    }
}
