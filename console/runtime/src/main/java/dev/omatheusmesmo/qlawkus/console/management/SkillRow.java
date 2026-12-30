package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;

import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import io.quarkus.qute.TemplateData;

/**
 * View model for one skill on {@code /console/skills}. A skill installed from a source is {@code installed} and
 * names that source; one written here or pasted has no recorded source and is {@code local}. {@code writer} says who
 * wrote it, {@code created} is null when that was not recorded, and {@code aside} says why no prompt lists it.
 */
@TemplateData
public record SkillRow(String name, String description, String source, String writer, TimeLabel created, String aside,
        boolean bundled) {

    static SkillRow of(SkillInfo skill, String source, ZoneId zone) {
        return new SkillRow(skill.name(), skill.description(), source, writer(skill.creator()),
                TimeLabel.of(skill.createdAt(), zone), aside(skill.state()), skill.creator() == SkillCreator.BUNDLED);
    }

    public String state() {
        return source == null ? "local" : "installed";
    }

    private static String writer(SkillCreator creator) {
        return switch (creator) {
            case LEARNED -> "Learned from a conversation";
            case AGENT -> "Written by the agent";
            case INSTALLED -> "Installed";
            case BUNDLED -> "Comes with an extension";
            case UNKNOWN -> "Writer not recorded";
        };
    }

    private static String aside(SkillState state) {
        return switch (state) {
            case ACTIVE, STALE -> null;
            case ARCHIVED -> "Archived";
            case PROPOSED -> "Proposed";
        };
    }
}
