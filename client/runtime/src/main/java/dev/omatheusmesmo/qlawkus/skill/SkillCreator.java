package dev.omatheusmesmo.qlawkus.skill;

/**
 * Who wrote a skill first. It decides what the agent may change by itself: what it learned or wrote, and nothing else.
 * Where an installed skill came from is its {@link SkillOrigin}.
 */
public enum SkillCreator {
    /** Kept from a finished turn, without anybody asking for it. */
    LEARNED,
    /** Written with the agent's own tool. */
    AGENT,
    /** Installed from a registry, a link, a file or a pasted text. */
    INSTALLED,
    /** Comes inside an extension, and is never stored. */
    BUNDLED,
    /** Written by hand into the skills folder, or by a release that did not record it. */
    UNKNOWN;

    /** Whether the agent may improve the skill without being asked. */
    public boolean isTheAgent() {
        return this == LEARNED || this == AGENT;
    }

    /**
     * Whether a proposal of this writer becomes active after so many uses. A use is a decision of the model, so what
     * somebody else wrote waits for the owner.
     */
    public boolean promotes(long uses, int promoteAfterUses) {
        return isTheAgent() && uses >= promoteAfterUses;
    }

    /** Who a skill belongs to once this one saves over it: an edit changes nothing, an install replaces all of it. */
    public SkillCreator over(SkillCreator first) {
        return this == INSTALLED ? this : first;
    }
}
