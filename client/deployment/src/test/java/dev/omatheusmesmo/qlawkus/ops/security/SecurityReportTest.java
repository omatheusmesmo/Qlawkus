package dev.omatheusmesmo.qlawkus.ops.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SecurityReportTest {

    @TempDir
    Path directory;

    private Optional<String> state = Optional.of("mode=yolo");

    @Test
    void anAcknowledgedFindingStopsWarningAndStaysVisibleAfterARestart() {
        assertEquals(List.of("security: fixture: mode=yolo. Set mode=hitl"), warnings(report()));

        report().acknowledge("fixture", " I test skills here ", "owner");

        SecurityFinding finding = report().findings().getFirst();
        assertTrue(finding.acknowledged());
        assertEquals("I test skills here", finding.acknowledgement().reason());
        assertEquals("owner", finding.acknowledgement().by());
        assertEquals(List.of(), warnings(report()));
        assertEquals("findings=1 acknowledged=1", new SecurityDiagnostics(report()).lines().getFirst().summary());
    }

    @Test
    void anAcknowledgementIsForOneStateAndNotForWorseOnes() {
        report().acknowledge("fixture", "one channel", "owner");
        state = Optional.of("mode=yolo channels=all");

        SecurityFinding finding = report().findings().getFirst();

        assertFalse(finding.acknowledged());
        assertEquals("mode=yolo", finding.acknowledgement().state());
        assertEquals(1, warnings(report()).size());
    }

    @Test
    void withdrawingMakesItWarnAgain() {
        SecurityReport report = report();
        report.acknowledge("fixture", "for now", "owner");

        assertTrue(report.withdraw("fixture", "owner"));
        assertFalse(report.withdraw("fixture", "owner"));

        assertNull(report().findings().getFirst().acknowledgement());
    }

    @Test
    void onlyAFindingWithAReasonCanBeAcknowledged() {
        SecurityReport report = report();

        assertThrows(NoSuchElementException.class, () -> report.acknowledge("nonesuch", "why", "owner"));
        assertThrows(IllegalArgumentException.class, () -> report.acknowledge("fixture", " ", "owner"));
        assertThrows(IllegalArgumentException.class, () -> report.acknowledge("fixture", null, "owner"));
        assertThrows(IllegalArgumentException.class,
                () -> report.acknowledge("fixture", "a".repeat(SecurityReport.LONGEST_REASON + 1), "owner"));
        state = Optional.empty();
        assertThrows(IllegalStateException.class, () -> report.acknowledge("fixture", "why", "owner"));
    }

    @Test
    void aFileThatCannotBeReadMakesEveryFindingWarn() throws IOException {
        report().acknowledge("fixture", "why", "owner");
        Files.writeString(directory.resolve("acknowledgements.json"), "{ broken");

        assertEquals(1, warnings(report()).size());
    }

    @Test
    void aSettingThatCannotBeReadIsAFindingAndTheHighestLevelComesFirst() {
        SecurityChecks broken = () -> List.of(check("broken", SecurityCheck.Level.HIGH, () -> {
            throw new IllegalStateException("a secret in a message");
        }));

        List<SecurityFinding> findings = new SecurityReport(List.of(fixture(), broken), acknowledgements()).findings();

        assertEquals(List.of("broken", "fixture"), findings.stream().map(SecurityFinding::id).toList());
        assertEquals("unknown (IllegalStateException)", findings.getFirst().state());
    }

    private SecurityReport report() {
        return new SecurityReport(List.of(fixture()), acknowledgements());
    }

    private SecurityAcknowledgements acknowledgements() {
        return new SecurityAcknowledgements(directory.resolve("acknowledgements.json"));
    }

    private SecurityChecks fixture() {
        return () -> List.of(check("fixture", SecurityCheck.Level.MEDIUM, () -> state));
    }

    private static SecurityCheck check(String id, SecurityCheck.Level level, Supplier<Optional<String>> state) {
        return new SecurityCheck(id, level, "Something can go wrong.", "Set mode=hitl", List.of("mode"), state);
    }

    private static List<String> warnings(SecurityReport report) {
        return new SecurityDiagnostics(report).warnings();
    }
}
