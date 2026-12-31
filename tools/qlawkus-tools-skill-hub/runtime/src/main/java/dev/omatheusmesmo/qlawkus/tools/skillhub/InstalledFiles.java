package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.check.SkillCheck;
import dev.omatheusmesmo.qlawkus.skill.check.SkillContent;
import dev.omatheusmesmo.qlawkus.skill.check.SkillFinding;

/** Lets the owner take the changed files of an installed skill for the installed ones. No tool of the agent does this. */
@ApplicationScoped
class InstalledFiles {

    private final SkillStore skills;
    private final SkillCheck check;

    @Inject
    InstalledFiles(SkillStore skills, SkillCheck check) {
        this.skills = skills;
        this.check = check;
    }

    /**
     * @param accepted the digests of what the owner saw the findings of
     * @throws IllegalArgumentException when there is no such skill
     * @throws SkillHeldException when the check finds something that is not accepted
     */
    void accept(String name, Set<String> accepted) {
        Skill skill = skills.get(name).orElseThrow(() -> new IllegalArgumentException("There is no skill '" + name + "'."));
        SkillContent content = new SkillContent(skill.name(), skill.description(), skill.body(), scripts(skills, name),
                skills.originOf(name).map(SkillOrigin::source).orElse(null));
        List<SkillFinding> findings = check.check(content);
        if (!findings.isEmpty() && !accepted.contains(content.digest())) {
            throw new SkillHeldException(content, findings);
        }
        if (!skills.acceptFiles(name)) {
            throw new IllegalArgumentException(
                    "The files of '" + name + "' are not kept on disk, so there is nothing to accept.");
        }
    }

    /** The scripts a skill has now, by their path. */
    static Map<String, byte[]> scripts(SkillStore skills, String name) {
        Optional<SkillScripts> found = skills.scriptsOf(name);
        Map<String, byte[]> scripts = new HashMap<>();
        if (found.isEmpty()) {
            return scripts;
        }
        try {
            for (Map.Entry<String, Path> script : found.get().byPath().entrySet()) {
                scripts.put(script.getKey(), Files.readAllBytes(script.getValue()));
            }
            return scripts;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read the scripts of '" + name + "'", e);
        }
    }
}
