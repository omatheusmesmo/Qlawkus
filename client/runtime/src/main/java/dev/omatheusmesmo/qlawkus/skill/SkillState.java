package dev.omatheusmesmo.qlawkus.skill;

/**
 * Lifecycle state of a skill. {@code ACTIVE} skills appear in the injected index; {@code STALE}
 * ones are unused but still injected; {@code ARCHIVED} ones are excluded from the index (to keep
 * the prompt compact) but remain loadable on demand. Using a skill revives it to {@code ACTIVE}.
 * A {@code PROPOSED} one was learned from a turn and waits, outside the index, for the owner to accept it.
 */
public enum SkillState {
    ACTIVE,
    STALE,
    ARCHIVED,
    PROPOSED;

    /** Whether the skill is in the index that every prompt carries. */
    public boolean isInjected() {
        return this == ACTIVE || this == STALE;
    }
}
