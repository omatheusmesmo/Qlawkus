package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

import io.quarkus.qute.TemplateData;

/**
 * A proposed skill on {@code /console/skills}, with the steps the owner reads before accepting it and the names of the
 * skills that are archived then.
 */
@TemplateData
public record ProposedSkillRow(SkillRow skill, String steps, List<String> replaces) {

    /** Whether someone else wrote the skill, so the owner brought it. */
    public boolean fromOutside() {
        return skill.installed();
    }

    /** Where the skill comes from. */
    public String writer() {
        return replaces.isEmpty() ? skill.writer() : "Written by the agent to replace " + String.join(", ", replaces);
    }
}
