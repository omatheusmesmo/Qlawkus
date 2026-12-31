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

    /** How the files of a skill are named where they are recorded: this one, or {@link #SCRIPTS} and the path of a script. */
    String TEXT = "SKILL.md";

    String SCRIPTS = "scripts/";

    /**
     * The skill index (name + description only) used for prompt injection. Excludes
     * {@link SkillState#ARCHIVED} and {@link SkillState#PROPOSED} skills so the prompt stays compact; both remain
     * loadable via {@link #get(String)}.
     */
    List<SkillSummary> index();

    /** Every skill with its state, the bundled ones included, for whoever manages them. */
    List<SkillInfo> inventory();

    /** Whether there is no skill at all. Asked on every round of a turn, so a store on files reads none of them. */
    default boolean isEmpty() {
        return index().isEmpty();
    }

    /** The full skill, including its Markdown body, or empty if no skill has that name. */
    Optional<Skill> get(String name);

    /**
     * Creates or replaces a skill in the owned, writable root, and returns the saved skill.
     * Propagates a {@link RuntimeException} when persistence fails.
     *
     * @param creator who a new skill belongs to; one that exists keeps its own unless an install replaces it
     */
    Skill save(Skill skill, SkillCreator creator);

    /** Saves a skill whose writer is not known. */
    default Skill save(Skill skill) {
        return save(skill, SkillCreator.UNKNOWN);
    }

    /**
     * Keeps what the agent learned from a turn without being asked. A new skill waits as {@link SkillState#PROPOSED};
     * one that exists is improved in place, and a proposal stays one.
     */
    Skill learn(Skill skill);

    /**
     * Keeps a skill someone else wrote as {@link SkillState#PROPOSED}, for the owner to read first. It counts as installed,
     * and only {@link #accept(String)} makes it active, however often it is used.
     *
     * @throws IllegalStateException when there is a skill with that name
     */
    Skill propose(Skill skill);

    /** Makes a proposal {@link SkillState#ACTIVE}. Returns {@code false} when there is no proposal with that name. */
    boolean accept(String name);

    /** Deletes the proposals that were not used, improved or pinned for {@code days}, and returns how many. */
    int expireProposals(int days);

    /** Removes a skill from the owned root. Returns {@code true} if a skill was removed. */
    boolean delete(String name);

    /**
     * Records that a skill was followed or that its script ran: bumps its usage count and last-used time and
     * revives it to {@link SkillState#ACTIVE}, a proposal of the agent only after
     * {@code qlawkus.skills.proposals.promote-after-uses} of them and one of somebody else never. Best-effort: never throws,
     * and is a no-op for
     * read-only bundled skills.
     */
    void recordUse(String name);

    /**
     * Pins or unpins a skill. Pinned skills are never auto-transitioned by
     * {@link #sweepLifecycle(int, int)}. Returns {@code true} if the skill exists.
     */
    boolean setPinned(String name, boolean pinned);

    /**
     * Takes a skill out of the index, or puts an archived one back as if it had just been used. Returns {@code false},
     * changing nothing, for a proposal, a bundled skill and one that does not exist, and when a pinned one is to be
     * archived.
     */
    boolean setArchived(String name, boolean archived);

    /**
     * Transitions skills by recency: those unused beyond {@code staleAfterDays} become
     * {@link SkillState#STALE}, those unused beyond {@code archiveAfterDays} become
     * {@link SkillState#ARCHIVED}. None goes back to a younger state: only a use or the owner brings an archived
     * skill back. Pinned skills and proposals are skipped. Returns the number of skills whose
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

    /** The recorded files of a skill that came from outside, each path with its digest, or empty when nobody recorded them. */
    default Map<String, String> installedFiles(String name) {
        return Map.of();
    }

    /**
     * How the files of a skill that came from outside differ from the ones that were installed, or empty when nobody
     * recorded them: a skill of the agent or of the owner, one from an older release, or a backend that keeps no files. An
     * edit made through this store is not a change. Reads and hashes every file, so never ask it for each turn.
     */
    default Optional<SkillChanges> changesSinceInstall(String name) {
        return Optional.empty();
    }

    /**
     * Takes the files of a skill as they are now for the installed ones. Only the owner decides that. Returns {@code false}
     * when there is no such skill or the backend keeps no files.
     */
    default boolean acceptFiles(String name) {
        return false;
    }

    /**
     * Proves this store could persist a change right now, without changing anything, because readiness
     * calls it on every poll. Throws when a write would fail: a read-only volume, a root owned by
     * another uid, a read-only database session, or a missing table privilege.
     */
    void verifyWritable();
}
