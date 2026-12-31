package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;

/**
 * Client SPI for a remote skill registry (search + install + publish). Qlawkus does not host a hub;
 * it speaks to an external registry (skills.sh by default, the agentskills.io ecosystem) over HTTP,
 * and additionally discovers skills from any host serving a {@code /.well-known/agent-skills/}
 * index. This lives in the optional {@code qlawkus-tools-skill-hub} extension so a locked-down
 * distribution can omit the outward-facing capability entirely (module absent), not merely disable
 * it by config.
 *
 * <p>
 * The default implementation is a {@code @DefaultBean} so it can be overridden without touching
 * callers.
 *
 * <p>
 * Installed skills are written to the owned skills root via {@link SkillStore#save(Skill)}, so a
 * freshly installed skill enters the injected index on the next turn (no restart). Implementations
 * must confine writes to the owned root and reject path traversal in skill names.
 */
public interface SkillHub {

    /** Searches the registry, returning at most {@code limit} hits, best match first. */
    List<SkillRef> search(String query, int limit);

    /**
     * Fetches the one skill {@code source} names (a single SKILL.md link, an {@code owner/repo} slug, a
     * gist) and saves it to the owned root, recording the source as its origin. Throws when the source
     * is a name, holds several skills, cannot be resolved, or carries an unsafe skill name.
     *
     * @param accepted digests of the contents the owner saw the findings of and wants anyway
     * @throws SkillHeldException when the check finds something and the content is not an accepted one
     */
    Skill install(String source, Set<String> accepted);

    /** {@link #install(String, Set)} with nothing accepted yet. */
    default Skill install(String source) {
        return install(source, Set.of());
    }

    /** Saves the one skill of a SKILL.md the owner pasted, which has no origin. Held as {@link #install(String, Set)}. */
    Skill installText(String text, Set<String> accepted);

    /**
     * Lists the skills a source holds without installing any: every SKILL.md under a repository folder,
     * every skill folder of an archive, or the single skill a link names. Throws when nothing is found.
     */
    List<SkillCandidate> discover(String source);

    /**
     * Reads one skill through the same checks as an install, and saves nothing.
     *
     * @param skill which one, when the source holds several, else {@code null}
     * @param script the path of a script file to read too, or {@code null}
     */
    SkillPreview preview(String source, String skill, String script);

    /**
     * Fetches (unless already read) and saves one candidate from {@link #discover(String)}. Held as
     * {@link #install(String, Set)}.
     */
    Skill installCandidate(SkillCandidate candidate, Set<String> accepted);

    /** {@link #installCandidate(SkillCandidate, Set)} with nothing accepted yet. */
    default Skill installCandidate(SkillCandidate candidate) {
        return installCandidate(candidate, Set.of());
    }

    /**
     * Reinstall a single source or a selected candidate. The resolved skill name must match
     * {@code expectedName} before the first write. Hubs without this check support fresh installs only. Held as
     * {@link #install(String, Set)}.
     */
    default Skill reinstall(String expectedName, String source, SkillCandidate candidate, Set<String> accepted) {
        throw new IllegalStateException("This skill hub does not support checking the name before an update.");
    }

    /**
     * Lists the skills in a file the owner uploaded: a SKILL.md, or a {@code .zip} or {@code .tar.gz} archive of
     * skill folders. Nothing is fetched or written. Candidates carry their text and the {@code upload:} source
     * name, so {@link #installCandidate(SkillCandidate, Set)} saves them without a second read.
     */
    List<SkillCandidate> discoverUpload(String fileName, byte[] content);

    /**
     * Renders {@code skill} to a SKILL.md and writes it into the configured publish directory (a path
     * the owner pushes from the host - the hub never runs {@code git push}), returning the written
     * file. Throws when the skill name is unsafe or the file cannot be written.
     */
    Path publish(Skill skill);
}
