package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;

import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import io.quarkus.qute.TemplateData;

/**
 * View model for one skill on {@code /console/skills}. A skill installed from a source is {@code installed} and
 * names that source; one written here or pasted has no recorded source and is {@code local}. {@code created} is null
 * when that was not recorded, and {@code replacement} names the accepted skill this one was archived for.
 */
@TemplateData
public record SkillRow(SkillInfo info, String source, TimeLabel created, String replacement) {

    static SkillRow of(SkillInfo skill, String source, String replacement, ZoneId zone) {
        return new SkillRow(skill, source, TimeLabel.of(skill.createdAt(), zone), replacement);
    }

    public String name() {
        return info.name();
    }

    public String description() {
        return info.description();
    }

    public String state() {
        return source == null ? "local" : "installed";
    }

    public boolean bundled() {
        return info.creator() == SkillCreator.BUNDLED;
    }

    public boolean installed() {
        return info.creator() == SkillCreator.INSTALLED;
    }

    public boolean archived() {
        return info.state() == SkillState.ARCHIVED;
    }

    /** Who wrote the skill. */
    public String writer() {
        return switch (info.creator()) {
            case LEARNED -> "Learned from a conversation";
            case AGENT -> "Written by the agent";
            case INSTALLED -> "Installed";
            case BUNDLED -> "Comes with an extension";
            case UNKNOWN -> "Writer not recorded";
        };
    }

    /** Why no prompt lists the skill, or null when one does. */
    public String aside() {
        return switch (info.state()) {
            case ACTIVE, STALE -> null;
            case ARCHIVED -> "Archived";
            case PROPOSED -> "Proposed";
        };
    }
}
