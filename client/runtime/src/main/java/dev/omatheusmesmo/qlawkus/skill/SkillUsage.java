package dev.omatheusmesmo.qlawkus.skill;

/**
 * Per-skill usage telemetry persisted by the markdown backend in a sidecar file. Times are epoch
 * milliseconds so the JSON round-trips without a Jackson time module. {@code lastUsedEpochMs} is
 * {@code 0} when the skill has never been used, and {@code createdEpochMs} when nobody recorded it.
 */
public record SkillUsage(long lastUsedEpochMs, long useCount, SkillState state, boolean pinned,
        SkillOrigin origin, SkillCreator creator, long createdEpochMs) {

    /** What is known of a skill that is there and was never recorded. */
    public static SkillUsage initial() {
        return new SkillUsage(0L, 0L, SkillState.ACTIVE, false, null, SkillCreator.UNKNOWN, 0L);
    }

    public static SkillUsage created(SkillCreator creator, SkillState state, long epochMs) {
        return new SkillUsage(0L, 0L, state, false, null, creator, epochMs);
    }

    /** One more use, which revives the skill. A proposal needs {@code promoteAfterUses} of them. */
    public SkillUsage usedAt(long epochMs, int promoteAfterUses) {
        long uses = useCount + 1;
        SkillState next = state == SkillState.PROPOSED && uses < promoteAfterUses ? state : SkillState.ACTIVE;
        return new SkillUsage(epochMs, uses, next, pinned, origin, creator, createdEpochMs);
    }

    /** Written over by {@code writer}, which cuts the tie to the source it was installed from. */
    public SkillUsage savedBy(SkillCreator writer) {
        return new SkillUsage(lastUsedEpochMs, useCount, SkillState.ACTIVE, pinned, null, writer.over(creator),
                createdEpochMs);
    }

    /** Improved from a turn. A proposal stays one. */
    public SkillUsage improved() {
        return withState(state == SkillState.PROPOSED ? state : SkillState.ACTIVE);
    }

    public SkillUsage withState(SkillState newState) {
        return new SkillUsage(lastUsedEpochMs, useCount, newState, pinned, origin, creator, createdEpochMs);
    }

    /** Archived, or back in the index as if it had just been used, so the next sweep does not archive it again. */
    public SkillUsage withArchived(boolean archived, long epochMs) {
        if (archived) {
            return withState(SkillState.ARCHIVED);
        }
        return state == SkillState.ARCHIVED
                ? new SkillUsage(epochMs, useCount, SkillState.ACTIVE, pinned, origin, creator, createdEpochMs)
                : this;
    }

    public SkillUsage withPinned(boolean newPinned) {
        return new SkillUsage(lastUsedEpochMs, useCount, state, newPinned, origin, creator, createdEpochMs);
    }

    public SkillUsage withOrigin(SkillOrigin newOrigin) {
        return new SkillUsage(lastUsedEpochMs, useCount, state, pinned, newOrigin, creator, createdEpochMs);
    }
}
