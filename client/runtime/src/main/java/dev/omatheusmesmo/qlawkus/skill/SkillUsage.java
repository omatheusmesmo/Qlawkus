package dev.omatheusmesmo.qlawkus.skill;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-skill usage telemetry persisted by the markdown backend in a sidecar file. Times are epoch
 * milliseconds so the JSON round-trips without a Jackson time module. {@code lastUsedEpochMs} is
 * {@code 0} when the skill has never been used, and {@code createdEpochMs} when nobody recorded it.
 *
 * @param files the files of a skill that came from outside, as they were installed: {@code SKILL.md} or
 *        {@code scripts/<path>} with the digest of its content. Empty for a skill whose files nobody recorded.
 */
public record SkillUsage(long lastUsedEpochMs, long useCount, SkillState state, boolean pinned,
        SkillOrigin origin, SkillCreator creator, long createdEpochMs, Map<String, String> files) {

    public SkillUsage {
        files = Map.copyOf(files);
    }

    /** What is known of a skill that is there and was never recorded. */
    public static SkillUsage initial() {
        return new SkillUsage(0L, 0L, SkillState.ACTIVE, false, null, SkillCreator.UNKNOWN, 0L, Map.of());
    }

    public static SkillUsage created(SkillCreator creator, SkillState state, long epochMs) {
        return new SkillUsage(0L, 0L, state, false, null, creator, epochMs, Map.of());
    }

    /** One more use, which revives the skill. A proposal stays one unless {@link SkillCreator#promotes} says otherwise. */
    public SkillUsage usedAt(long epochMs, int promoteAfterUses) {
        long uses = useCount + 1;
        SkillState next = state == SkillState.PROPOSED && !creator.promotes(uses, promoteAfterUses) ? state : SkillState.ACTIVE;
        return new SkillUsage(epochMs, uses, next, pinned, origin, creator, createdEpochMs, files);
    }

    /**
     * Written over by {@code writer}, which cuts the tie to the source it was installed from. The scripts are not part of
     * what is written, so what is known of them stays.
     */
    public SkillUsage savedBy(SkillCreator writer) {
        return new SkillUsage(lastUsedEpochMs, useCount, SkillState.ACTIVE, pinned, null, writer.over(creator),
                createdEpochMs, files).withoutText();
    }

    /** Improved from a turn. A proposal stays one. */
    public SkillUsage improved() {
        return withState(state == SkillState.PROPOSED ? state : SkillState.ACTIVE).withoutText();
    }

    public SkillUsage withState(SkillState newState) {
        return new SkillUsage(lastUsedEpochMs, useCount, newState, pinned, origin, creator, createdEpochMs, files);
    }

    /** Archived, or back in the index as if it had just been used, so the next sweep does not archive it again. */
    public SkillUsage withArchived(boolean archived, long epochMs) {
        if (archived) {
            return withState(SkillState.ARCHIVED);
        }
        return state == SkillState.ARCHIVED
                ? new SkillUsage(epochMs, useCount, SkillState.ACTIVE, pinned, origin, creator, createdEpochMs, files)
                : this;
    }

    public SkillUsage withPinned(boolean newPinned) {
        return new SkillUsage(lastUsedEpochMs, useCount, state, newPinned, origin, creator, createdEpochMs, files);
    }

    public SkillUsage withOrigin(SkillOrigin newOrigin) {
        return new SkillUsage(lastUsedEpochMs, useCount, state, pinned, newOrigin, creator, createdEpochMs, files);
    }

    public SkillUsage withFiles(Map<String, String> newFiles) {
        return new SkillUsage(lastUsedEpochMs, useCount, state, pinned, origin, creator, createdEpochMs, newFiles);
    }

    private SkillUsage withoutText() {
        Map<String, String> others = new HashMap<>(files);
        others.remove(SkillStore.TEXT);
        return withFiles(others);
    }

    /** Whether the scripts of this skill were installed, which stays known when the mark in their folder is gone. */
    boolean hasInstalledScripts() {
        return files.keySet().stream().anyMatch(file -> file.startsWith(SkillStore.SCRIPTS));
    }
}
