package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.List;
import java.util.stream.Collectors;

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

    public SkillHeldException(SkillContent content, List<SkillFinding> findings) {
        super("Nothing of '" + content.name() + "' was written, because the check found something the owner should see first: "
                + places(findings) + ".");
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

    public List<SkillFinding> findings() {
        return findings;
    }
}
