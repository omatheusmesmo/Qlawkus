package dev.omatheusmesmo.qlawkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import io.quarkus.deployment.ApplicationArchiveImpl;
import io.quarkus.paths.PathTree;

class BundledSkillsInJarTest {

    @TempDir
    Path directory;

    @Test
    void aSkillInsideTheJarOfAnExtensionIsBundled() throws IOException {
        Path jar = directory.resolve("extension.jar");
        try (var entries = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String entry : List.of("META-INF/", "META-INF/qlawkus-skills/", "META-INF/qlawkus-skills/greet/",
                    "META-INF/qlawkus-skills/greet/SKILL.md")) {
                entries.putNextEntry(new JarEntry(entry));
            }
            entries.write("""
                    ---
                    name: greet
                    description: Greets politely
                    ---
                    Say hello first.
                    """.getBytes(StandardCharsets.UTF_8));
        }

        try (var content = PathTree.ofDirectoryOrArchive(jar).open()) {
            var skills = ClientProcessor.skillsIn(List.of(new ApplicationArchiveImpl(null, content, null)));

            assertEquals(List.of("greet"), skills.stream().map(Skill::name).toList());
            assertEquals("Say hello first.", skills.getFirst().body().strip());
        }
    }
}
