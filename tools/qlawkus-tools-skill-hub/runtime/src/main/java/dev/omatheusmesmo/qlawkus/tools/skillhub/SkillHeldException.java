package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.omatheusmesmo.qlawkus.skill.SkillChanges;
import dev.omatheusmesmo.qlawkus.skill.check.SkillContent;
import dev.omatheusmesmo.qlawkus.skill.check.SkillFinding;

/**
 * An install that wrote nothing, because the check found something and nobody accepted this content. The message names the
 * places only, so it may go to the model.
 */
public final class SkillHeldException extends RuntimeException {

    private static final long serialVersionUID = 1L;
    private static final int SHOWN = 10;

    private final String skill;
    private final String source;
    private final String digest;
    private final transient List<SkillFinding> findings;
    private final transient SkillChanges changes;

    public SkillHeldException(SkillContent content, List<SkillFinding> findings) {
        this(content, findings, new SkillChanges(List.of(), List.of(), List.of()));
    }

    /** @param changes what it would change in the skill that is there, empty when there is none */
    public SkillHeldException(SkillContent content, List<SkillFinding> findings, SkillChanges changes) {
        super("Nothing of '" + content.name() + "' was written, because " + Stream.of(
                findings.isEmpty() ? "" : "the check found something the owner should see first: " + places(findings),
                changes.bringsScripts() ? "it brings other scripts than the installed ones: " + changes.describe() : "")
                .filter(reason -> !reason.isEmpty()).collect(Collectors.joining(", and ")) + ".");
        this.changes = changes;
        this.skill = content.name();
        this.source = content.source();
        this.digest = content.digest();
        this.findings = List.copyOf(findings);
    }

    /** The places of the first findings, with nothing of the text. */
    static String places(List<SkillFinding> findings) {
        return findings.stream().limit(SHOWN).map(SkillFinding::place).collect(Collectors.joining("; "))
                + (findings.size() > SHOWN ? "; and " + (findings.size() - SHOWN) + " more" : "");
    }

    public String skill() {
        return skill;
    }

    /** Where it came from, empty for a pasted text. */
    public String source() {
        return source;
    }

    /** What the owner accepts: this content and no other. */
    public String digest() {
        return digest;
    }

    public SkillChanges changes() {
        return changes;
    }

    public List<SkillFinding> findings() {
        return findings;
    }
}
