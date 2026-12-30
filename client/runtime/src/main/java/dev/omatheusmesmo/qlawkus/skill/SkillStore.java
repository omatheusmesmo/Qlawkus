package dev.omatheusmesmo.qlawkus.skill;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Storage SPI for the agent's procedural memory (skills). Backed by Markdown files by default
 * ({@link MarkdownSkillStore}); a pgvector-backed implementation overrides it when
 * {@code qlawkus.cognition.backend} selects it. The index ({@link #index()}) is cheap and meant
 * to be injected every turn; full bodies are fetched on demand via {@link #get(String)}
 * (progressive disclosure).
 */
public interface SkillStore {

    /**
     * The skill index (name + description only) used for prompt injection. Excludes
     * {@link SkillState#ARCHIVED} skills so the prompt stays compact; archived skills remain
     * loadable via {@link #get(String)}.
     */
    List<SkillSummary> index();

    /** Whether there is no skill at all. Asked on every round of a turn, so a store on files reads none of them. */
    default boolean isEmpty() {
        return index().isEmpty();
    }

    /** The full skill, including its Markdown body, or empty if no skill has that name. */
    Optional<Skill> get(String name);

    /**
     * Creates or replaces a skill in the owned, writable root, and returns the saved skill.
     * Propagates a {@link RuntimeException} when persistence fails.
     */
    Skill save(Skill skill);

    /** Removes a skill from the owned root. Returns {@code true} if a skill was removed. */
    boolean delete(String name);

    /**
     * Records that a skill was followed or that its script ran: bumps its usage count and last-used time and
     * revives it to {@link SkillState#ACTIVE}. Best-effort: never throws, and is a no-op for
     * read-only bundled skills.
     */
    void recordUse(String name);

    /**
     * Pins or unpins a skill. Pinned skills are never auto-transitioned by
     * {@link #sweepLifecycle(int, int)}. Returns {@code true} if the skill exists.
     */
    boolean setPinned(String name, boolean pinned);

    /**
     * Transitions skills by recency: those unused beyond {@code staleAfterDays} become
     * {@link SkillState#STALE}, those unused beyond {@code archiveAfterDays} become
     * {@link SkillState#ARCHIVED}. Pinned skills are skipped. Returns the number of skills whose
     * state changed.
     */
    int sweepLifecycle(int staleAfterDays, int archiveAfterDays);

    /**
     * Records where a skill was installed from, so it can be updated from the same source. Backends that
     * keep no provenance ignore the call; {@link #originOf(String)} then reports nothing for the skill.
     */
    default void recordOrigin(String name, SkillOrigin origin) {
    }

    /** The recorded install source of a skill, or empty when none was recorded. */
    default Optional<SkillOrigin> originOf(String name) {
        return Optional.empty();
    }

    /**
     * The scripts folder of a skill, or empty when the skill has none, is not on disk (a bundled skill, or a
     * backend that keeps no files), or the folder is a symbolic link.
     */
    default Optional<SkillScripts> scriptsOf(String name) {
        return Optional.empty();
    }

    /**
     * Replaces the scripts of an existing skill with {@code files} (relative path to content) and marks them
     * as installed from {@code source}. Returns {@code false} when the backend keeps no files, so nothing was
     * written. Throws {@link IllegalArgumentException} for a path that would leave the scripts folder.
     */
    default boolean saveScripts(String name, Map<String, byte[]> files, String source) {
        return false;
    }

    /**
     * Proves this store could persist a change right now, without changing anything, because readiness
     * calls it on every poll. Throws when a write would fail: a read-only volume, a root owned by
     * another uid, a read-only database session, or a missing table privilege.
     */
    void verifyWritable();
}
