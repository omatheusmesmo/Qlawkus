package dev.omatheusmesmo.qlawkus.skill;

import java.time.Instant;

/**
 * What the owner needs to know about a skill to keep, accept or delete it.
 *
 * @param createdAt when it was first saved; {@code null} when that was not recorded
 * @param lastActiveAt when it was last used, or written when it never was; {@code null} for a bundled skill
 */
public record SkillInfo(String name, String description, SkillState state, SkillCreator creator, Instant createdAt,
        Instant lastActiveAt, long uses, boolean pinned) {

    /** This skill as {@code known} knows its use, with the text it has here. */
    public SkillInfo with(SkillInfo known) {
        return new SkillInfo(name, description, known.state, known.creator, known.createdAt, known.lastActiveAt, known.uses,
                known.pinned);
    }
}
