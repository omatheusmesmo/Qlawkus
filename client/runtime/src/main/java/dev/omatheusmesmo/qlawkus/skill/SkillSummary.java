package dev.omatheusmesmo.qlawkus.skill;

import java.time.Instant;

/**
 * The lightweight index entry for a skill: only what is injected into the prompt every turn
 * ({@code name} + {@code description}), and what decides whose description is kept when the index is over its
 * ceiling. The full {@link Skill} body is fetched on demand.
 *
 * @param lastActiveAt when the skill was last used, or written when it never was; {@code null} when unknown, as
 *        for a bundled skill
 */
public record SkillSummary(String name, String description, Instant lastActiveAt, boolean pinned) {

    public SkillSummary(String name, String description) {
        this(name, description, null, false);
    }
}
