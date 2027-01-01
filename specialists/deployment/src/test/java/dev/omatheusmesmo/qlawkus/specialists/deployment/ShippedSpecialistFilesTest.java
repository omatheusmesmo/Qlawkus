package dev.omatheusmesmo.qlawkus.specialists.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.specialists.ShippedScore;
import dev.omatheusmesmo.qlawkus.specialists.ShippedSpecialist;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistDefinition;
import io.quarkus.deployment.ApplicationArchiveImpl;
import io.quarkus.paths.PathTree;

class ShippedSpecialistFilesTest {

    private static final String BODY = "Read the diff and name each risk.";

    @TempDir
    Path root;

    private final ShippedSpecialistFiles files = new ShippedSpecialistFiles();

    @Test
    void collectsTheRolesOfEveryArchiveInOrder() throws IOException {
        ship("first", "risk-review.md", role("risk-review", "description: Finds risks in a diff", BODY));
        ship("second", "docs-review.md",
                role("docs-review", "description: Checks a page\nmodel: default\ntools: []", "Read the page."));

        files.collect("org.example:first", root.resolve("first"));
        files.collect("org.example:none", root.resolve("absent"));
        files.collect("org.example:second", root.resolve("second"));

        assertEquals(List.of(new ShippedSpecialist("docs-review", "Checks a page", "Read the page.", null, null, true),
                new ShippedSpecialist("risk-review", "Finds risks in a diff", BODY, null, null, true)), files.roles());
    }

    @Test
    void readsARoleFromInsideTheJarOfAnExtension() throws IOException {
        Path jar = root.resolve("extension.jar");
        try (var entries = new JarOutputStream(Files.newOutputStream(jar))) {
            entries.putNextEntry(new JarEntry("META-INF/"));
            entries.putNextEntry(new JarEntry(ShippedSpecialistFiles.DIRECTORY + "/"));
            entries.putNextEntry(new JarEntry(ShippedSpecialistFiles.DIRECTORY + "/risk-review.md"));
            entries.write(role("risk-review", "description: Finds risks", BODY).getBytes(StandardCharsets.UTF_8));
        }

        try (var content = PathTree.ofDirectoryOrArchive(jar).open()) {
            files.collect(new ApplicationArchiveImpl(null, content, null));
        }

        assertEquals(List.of(new ShippedSpecialist("risk-review", "Finds risks", BODY, null, null, true)), files.roles());
    }

    @Test
    void readsTheAreaOfARoleAndTheScoreNextToIt() throws IOException {
        ship("first", "risk-review.md", role("risk-review", "description: Finds risks\narea: Engineering", BODY));
        ship("first", "risk-review.score.yml", score(BODY, 5));

        files.collect("org.example:first", root.resolve("first"));

        assertEquals(List.of(new ShippedSpecialist("risk-review", "Finds risks", BODY, "Engineering",
                new ShippedScore("maker/model", "2027-01-02", 9, 10), true)), files.roles());
    }

    @Test
    void readsARoleThatShipsSwitchedOff() throws IOException {
        ship("first", "risk-review.md",
                role("risk-review", "description: Finds risks\narea: Everyday\ndefault: off", BODY));

        files.collect("org.example:first", root.resolve("first"));

        assertFalse(files.roles().getFirst().enabledByDefault());
    }

    @Test
    void aScoreThatSaysNothingAboutTheRoleStopsTheBuild() throws IOException {
        refusesScore("other instructions", score("Read the diff.", 5));
        refusesScore("must name its model", score(BODY, 5).replace("maker/model", "''"));
        refusesScore("must name its model", score(BODY, 5).replace("2027-01-02", "''"));
        refusesScore("must name its model", score(BODY, 0));
        refusesScore("not valid YAML", "cases: [secret-text");
    }

    private void refusesScore(String reason, String score) throws IOException {
        ship("broken", "risk-review.score.yml", score);
        refuses(reason, role("risk-review", "description: Finds risks", BODY));
    }

    private static String score(String instructions, int runs) {
        return """
                role: risk-review
                model: maker/model
                measured: 2027-01-02
                instructions: %s
                cases:
                - name: a risk
                  passed: %d
                  runs: %d
                - name: no risk
                  passed: %d
                  runs: %d
                """.formatted(sha256(instructions), Math.max(0, runs - 1), runs, runs, runs);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Test
    void theSameRoleFromTwoArchivesStopsTheBuildAndNamesBoth() throws IOException {
        ship("first", "risk-review.md", role("risk-review", "description: Finds risks", BODY));
        ship("second", "risk-review.md", role("risk-review", "description: Finds others", BODY));
        files.collect("org.example:first", root.resolve("first"));

        String message = assertThrows(IllegalStateException.class,
                () -> files.collect("org.example:second", root.resolve("second"))).getMessage();

        assertTrue(message.contains("org.example:first") && message.contains("org.example:second"), message);
    }

    @Test
    void aRoleThatCannotBeUsedStopsTheBuildAndItsTextIsNotRepeated() throws IOException {
        refuses("frontmatter", BODY);
        refuses("frontmatter", "---\nname: risk-review\n" + BODY);
        refuses("not valid YAML", role("risk-review", "description: \"unclosed secret-text", BODY));
        refuses("may only hold", role("risk-review", "description: Finds risks\nsecret-text: 1", BODY));
        refuses("area must hold", role("risk-review", "description: Finds risks\narea: " + "x".repeat(41), BODY));
        refuses("file name", role("other-name", "description: Finds risks", BODY));
        refuses("name must be", role("Risk Review", "description: Finds risks", BODY));
        refuses("description must hold", role("risk-review", "model: default", BODY));
        refuses("description must hold", role("risk-review", "description: " + "x".repeat(201), BODY));
        refuses("description must be text", role("risk-review", "description: [secret-text]", BODY));
        refuses("has no tools", role("risk-review", "description: Finds risks\ntools: [readFile]", BODY));
        refuses("has no tools", role("risk-review", "description: Finds risks\ntools: readFile", BODY));
        refuses("tools must be a list", role("risk-review", "description: Finds risks\ntools: 1", BODY));
        refuses("model must be default", role("risk-review", "description: Finds risks\nmodel: primary", BODY));
        refuses("the instructions must hold", role("risk-review", "description: Finds risks", " "));
        refuses("the instructions must hold", role("risk-review", "description: Finds risks",
                "x".repeat(SpecialistDefinition.MAX_INSTRUCTIONS + 1)));
        refuses("private key", role("risk-review", "description: Finds risks",
                "secret-text -----BEGIN PRIVATE KEY-----"));
    }

    private void refuses(String reason, String content) throws IOException {
        ship("broken", "risk-review.md", content);
        var failure = assertThrows(IllegalStateException.class,
                () -> new ShippedSpecialistFiles().collect("org.example:broken", root.resolve("broken")));
        assertTrue(failure.getMessage().contains(reason), failure.getMessage());
        assertTrue(failure.getMessage().contains("org.example:broken")
                && failure.getMessage().contains("risk-review.md"), failure.getMessage());
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            assertFalse(String.valueOf(cause.getMessage()).contains("secret-text"), cause.getMessage());
        }
    }

    private void ship(String archive, String file, String content) throws IOException {
        Path directory = root.resolve(archive).resolve(ShippedSpecialistFiles.DIRECTORY);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(file), content);
    }

    private static String role(String name, String frontmatter, String body) {
        return "---\nname: " + name + "\n" + frontmatter + "\n---\n" + body + "\n";
    }
}
