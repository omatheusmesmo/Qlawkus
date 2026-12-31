package dev.omatheusmesmo.qlawkus.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityFinding;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityReport;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** The checks of every module of the reference distribution, held against the documentation. */
@QuarkusTest
@QuarkusTestResource(value = ScriptedModel.class, restrictToAnnotatedClass = true)
@TestProfile(FixedPromptSizeTest.Published.class)
class SecurityChecksTest {

    private static final Path DOCS = Path.of("..", "site", "content");

    @Inject
    SecurityReport report;

    @Test
    void everySettingOfACheckExistsAndEveryCheckIsDocumented() throws IOException {
        String reference = reference();
        String guide = Files.readString(DOCS.resolve("operations.adoc"));

        for (SecurityCheck check : report.checks()) {
            assertTrue(guide.contains("[[security-" + check.id() + "]]"), check.id() + " is not in operations.adoc");
            for (String setting : check.settings()) {
                assertTrue(documented(reference, setting),
                        check.id() + " names " + setting + ", which is not in the configuration reference");
            }
        }
    }

    @Test
    void theReferenceDistributionNamesTheRisksItStartsWith() {
        List<SecurityFinding> findings = report.findings();

        assertEquals(Set.of("commands-run-as-agent", "skill-install-unreviewed"),
                findings.stream().map(SecurityFinding::id).collect(Collectors.toSet()));
        findings.forEach(finding -> assertTrue(finding.action().startsWith("Set qlawkus."), finding.action()));
    }

    /** A map of settings is documented once, as its name with the key in quotes: {@code default."defaults"}. */
    private static boolean documented(String reference, String setting) {
        String property = "config_property_copy_button:+++";
        String map = setting.substring(0, setting.lastIndexOf('.'));
        return !setting.contains("\"") && Stream.of(setting + "+++", setting + ".\"", map + ".\"")
                .anyMatch(name -> reference.contains(property + name));
    }

    private static String reference() throws IOException {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> tables = Files.list(DOCS.resolve("includes"))) {
            for (Path table : tables.toList()) {
                all.append(Files.readString(table));
            }
        }
        return all.toString();
    }
}
