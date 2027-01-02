package dev.omatheusmesmo.qlawkus.specialists.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.specialists.ShippedCrewTemplate;
import dev.omatheusmesmo.qlawkus.specialists.ShippedCrewTemplateTask;
import io.quarkus.deployment.ApplicationArchiveImpl;
import io.quarkus.paths.PathTree;

class ShippedCrewTemplateFilesTest {

    @TempDir
    Path root;

    private final ShippedCrewTemplateFiles files = new ShippedCrewTemplateFiles();

    @Test
    void collectsTemplatesFromEveryArchiveInSortedOrder() throws IOException {
        ship("first", "research.yml", """
                id: research
                title: Research topic
                placeholders:
                  - question
                tasks:
                  - name: gather
                    brief: Read sources for Inputs.
                    access: read
                    tools:
                      - searchWeb
                      - fetchUrl
                """);
        ship("second", "audit.yml", """
                id: audit
                title: Audit notes
                tasks:
                  - name: check
                    brief: Check notes.
                    access: read
                    specialist: fact-checker
                """);

        files.collect("org.example:first", root.resolve("first"));
        files.collect("org.example:none", root.resolve("absent"));
        files.collect("org.example:second", root.resolve("second"));

        assertEquals(List.of(
                new ShippedCrewTemplate("audit", "Audit notes", List.of(),
                        List.of(new ShippedCrewTemplateTask("check", "Check notes.", "read", List.of(), "default",
                                List.of(), false, "fact-checker"))),
                new ShippedCrewTemplate("research", "Research topic", List.of("question"),
                        List.of(new ShippedCrewTemplateTask("gather", "Read sources for Inputs.", "read",
                                List.of("searchWeb", "fetchUrl"), "default", List.of(), false, null)))),
                files.templates());
    }

    @Test
    void readsATemplateFromInsideTheJarOfAnExtension() throws IOException {
        Path jar = root.resolve("extension.jar");
        String yaml = """
                id: research
                title: Research topic
                tasks:
                  - name: gather
                    brief: Read sources.
                """;
        try (var entries = new JarOutputStream(Files.newOutputStream(jar))) {
            entries.putNextEntry(new JarEntry("META-INF/"));
            entries.putNextEntry(new JarEntry(ShippedCrewTemplateFiles.DIRECTORY + "/"));
            entries.putNextEntry(new JarEntry(ShippedCrewTemplateFiles.DIRECTORY + "/research.yml"));
            entries.write(yaml.getBytes(StandardCharsets.UTF_8));
        }

        try (var content = PathTree.ofDirectoryOrArchive(jar).open()) {
            files.collect(new ApplicationArchiveImpl(null, content, null));
        }

        assertEquals(List.of(new ShippedCrewTemplate("research", "Research topic", List.of(),
                List.of(new ShippedCrewTemplateTask("gather", "Read sources.", "read", List.of(), "default",
                        List.of(), false, null)))),
                files.templates());
    }

    @Test
    void duplicateTemplateFromTwoArchivesStopsTheBuildAndNamesBoth() throws IOException {
        String yaml = """
                id: research
                title: Research topic
                tasks:
                  - name: gather
                    brief: Read sources.
                """;
        ship("first", "research.yml", yaml);
        ship("second", "research.yml", yaml);
        files.collect("org.example:first", root.resolve("first"));

        String message = assertThrows(IllegalStateException.class,
                () -> files.collect("org.example:second", root.resolve("second"))).getMessage();

        assertTrue(message.contains("org.example:first") && message.contains("org.example:second"), message);
    }

    @Test
    void invalidTemplatesStopTheBuildWithoutRepeatingTheirText() throws IOException {
        refuses("not valid YAML", "tasks: [secret-text");
        refuses("unattended", """
                id: research
                title: Research topic
                unattended: true
                tasks:
                  - name: gather
                    brief: secret-text
                """);
        refuses("unattended", """
                id: research
                title: Research topic
                unattended: "yes"
                tasks:
                  - name: gather
                    brief: secret-text
                """);
        refuses("may only hold", """
                id: research
                title: Research topic
                secret-text: 1
                tasks:
                  - name: gather
                    brief: Read sources.
                """);
        refuses("file name", """
                id: other
                title: Research topic
                tasks:
                  - name: gather
                    brief: Read sources.
                """);
        refuses("title", """
                id: research
                title: ""
                tasks:
                  - name: gather
                    brief: Read sources.
                """);
        refuses("placeholder name", """
                id: research
                title: Research topic
                placeholders:
                  - BadName
                tasks:
                  - name: gather
                    brief: Read sources.
                """);
        refuses("unique", """
                id: research
                title: Research topic
                placeholders:
                  - topic
                  - topic
                tasks:
                  - name: gather
                    brief: Read sources.
                """);
        refuses("task", """
                id: research
                title: Research topic
                tasks: []
                """);
        refuses("Model tier", """
                id: research
                title: Research topic
                tasks:
                  - name: gather
                    brief: Read sources.
                    model: primary
                """);
        refuses("access", """
                id: research
                title: Research topic
                tasks:
                  - name: gather
                    brief: Read sources.
                    access: admin
                """);
        refuses("unknown task", """
                id: research
                title: Research topic
                tasks:
                  - name: check
                    brief: Check sources.
                    after:
                      - missing
                """);
        refuses("cycle", """
                id: research
                title: Research topic
                tasks:
                  - name: a
                    brief: First.
                    after:
                      - b
                  - name: b
                    brief: Second.
                    after:
                      - a
                """);
        refuses("depth", """
                id: research
                title: Research topic
                tasks:
                  - name: a
                    brief: One.
                  - name: b
                    brief: Two.
                    after: [a]
                  - name: c
                    brief: Three.
                    after: [b]
                  - name: d
                    brief: Four.
                    after: [c]
                  - name: e
                    brief: Five.
                    after: [d]
                """);
        refuses("worktree", """
                id: research
                title: Research topic
                tasks:
                  - name: gather
                    brief: Read sources.
                    worktree: secret-text
                """);
        refuses("credentials", """
                id: research
                title: Research topic
                tasks:
                  - name: gather
                    brief: secret-text -----BEGIN PRIVATE KEY-----
                """);
    }

    private void refuses(String reason, String content) throws IOException {
        ship("broken", "research.yml", content);
        var failure = assertThrows(IllegalStateException.class,
                () -> new ShippedCrewTemplateFiles().collect("org.example:broken", root.resolve("broken")));
        assertTrue(failure.getMessage().contains(reason), failure.getMessage());
        assertTrue(failure.getMessage().contains("org.example:broken")
                && failure.getMessage().contains("research.yml"), failure.getMessage());
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            assertFalse(String.valueOf(cause.getMessage()).contains("secret-text"), cause.getMessage());
        }
    }

    private void ship(String archive, String file, String content) throws IOException {
        Path directory = root.resolve(archive).resolve(ShippedCrewTemplateFiles.DIRECTORY);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(file), content);
    }
}
