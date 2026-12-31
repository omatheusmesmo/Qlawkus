package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.skills.FileSystemSkill;
import dev.langchain4j.skills.FileSystemSkillLoader;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.skill.Skill;

/** Reads the {@code SKILL.md} of an archive as the store reads its own. */
@ApplicationScoped
class ArchivedSkills {

    private final Path directory;

    @Inject
    ArchivedSkills(AgentConfig config) {
        this(Path.of(config.state().root(), ImportService.DIRECTORY));
    }

    ArchivedSkills(Path directory) {
        this.directory = directory;
    }

    /** Reads it from a folder of its own that is gone afterwards. */
    Skill read(byte[] content) throws IOException {
        Path folder = Files.createTempDirectory(Files.createDirectories(directory), "skill");
        Path file = folder.resolve("SKILL.md");
        try {
            Files.write(file, content);
            FileSystemSkill parsed = FileSystemSkillLoader.loadSkill(folder);
            return new Skill(parsed.name(), parsed.description() == null ? "" : parsed.description(), parsed.content());
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(folder);
        }
    }

    /** Whether the agent has this text, but for the line that says someone else wrote it. */
    static boolean isSame(Skill there, Skill archived) {
        return there.description().equals(archived.description()) && (there.body().strip().equals(archived.body().strip())
                || there.body().strip().equals(OutsideMarks.onInstalled(archived.body()).strip()));
    }
}
