package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.check.SkillFinding;

/**
 * A skill as an install would save it, before it is on disk.
 *
 * @param scripts the paths of the script files that would come with it
 * @param script the one that was asked for, with its content
 * @param findings what the owner should see before an install
 */
public record SkillPreview(Skill skill, List<String> scripts, Optional<SkillScript> script, List<SkillFinding> findings) {

    public SkillPreview {
        scripts = List.copyOf(scripts);
        findings = List.copyOf(findings);
    }
}
