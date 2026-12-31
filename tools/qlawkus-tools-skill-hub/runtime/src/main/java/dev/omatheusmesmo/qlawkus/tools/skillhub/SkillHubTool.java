package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.approval.ApprovedExecution;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillChanges;
import dev.omatheusmesmo.qlawkus.skill.SkillFrontmatter;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import dev.omatheusmesmo.qlawkus.skill.check.SkillFinding;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.Toolkit;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.OutlivesTheTurn;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolEgress;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;
import dev.omatheusmesmo.qlawkus.tools.skillhub.FlaggedSkillAction.FromSource;
import dev.omatheusmesmo.qlawkus.tools.skillhub.FlaggedSkillAction.FromText;
import dev.omatheusmesmo.qlawkus.tools.skillhub.FlaggedSkillAction.Selected;
import dev.omatheusmesmo.qlawkus.tools.skillhub.FlaggedSkillAction.Update;
import dev.omatheusmesmo.qlawkus.tools.skillhub.SkillHubConfig.ApprovalMode;
import dev.omatheusmesmo.qlawkus.tools.skillhub.SkillSelection.Installs;
import dev.omatheusmesmo.qlawkus.tools.skillhub.SkillSource.NameSource;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;

/**
 * Lets the agent reach a remote skill registry mid-conversation: discover skills others published,
 * install them into its own procedural memory, update them from where they came from, and publish its
 * own. Installed skills land in the owned root, so they enter the injected skills index on the next
 * turn (no restart).
 *
 * <p>
 * A skill the check finds something in is never written by a tool, in any mode: {@link FlaggedSkillAction} asks the owner.
 *
 * <p>
 * Every writing tool honors {@link SkillHubConfig#approvalMode()}: in {@code yolo} it writes
 * immediately; in {@code hitl} the platform's durable approval gate holds the call until the owner
 * approves it ({@link SkillHubApprovalRequirement}), and the tool itself writes only inside that approved
 * execution. Publish writes to the configured directory only (never {@code git push}); the owner pushes
 * from the host.
 */
@QlawTool
@Toolkit(name = "skill-hub", description = "search, install, update and publish skills")
@ApplicationScoped
public class SkillHubTool implements ApprovalSummary, FollowUpTools {

    private static final Set<String> FOLLOW_UPS = Set.of("updateSkill", "publishSkill");

    private static final String NOT_APPROVED = "Nothing was written: this change needs the owner's approval, which the platform asks for. Do not "
            + "retry; tell the owner it is waiting.";

    private final SkillHub skillHub;
    private final SkillStore skillStore;
    private final SkillHubConfig config;
    private final FlaggedSkillAction flagged;

    @Inject
    public SkillHubTool(SkillHub skillHub, SkillStore skillStore, SkillHubConfig config, FlaggedSkillAction flagged) {
        this.flagged = flagged;
        this.skillHub = skillHub;
        this.skillStore = skillStore;
        this.config = config;
    }

    @Override
    public Set<String> followUps() {
        return FOLLOW_UPS;
    }

    @Override
    public boolean hasSubject(String toolName, String conversation) {
        return !skillStore.isEmpty();
    }

    @Tool("""
            Search a remote skill registry for reusable skills (how-to procedures) published by others. \
            Use this when the owner wants a capability you do not yet have a skill for, before authoring \
            one from scratch. Returns matching skills with the 'source' you pass to installSkill.""")
    public String searchSkillHub(@P("What the skill should do, in a few words") String query) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (query == null || query.isBlank()) {
            return "Provide a search query describing the skill you need.";
        }
        try {
            List<SkillRef> hits = skillHub.search(query.strip(), config.maxResults());
            if (hits.isEmpty()) {
                return "No skills found for: " + query;
            }
            return "Found " + hits.size() + " skill(s):\n" + formatHits(hits);
        } catch (RuntimeException e) {
            Log.warnf(e, "searchSkillHub failed");
            Log.debugf("searchSkillHub query: '%s'", query);
            return "Skill search failed: " + e.getMessage();
        }
    }

    /**
     * Installs the one skill a source names, or the best match for a plain skill name. A failed install
     * throws instead of returning text: the tool framework turns the exception into an error result for
     * the model, and {@code MeteredToolExecutor} counts it as {@code outcome=error}.
     */
    @Tool("""
            Install one skill from a source: a skill name to search for, an owner/repo or owner/repo/skill \
            slug, or a link (a SKILL.md, GitHub, GitLab, Bitbucket or gist link, or a single-skill folder). \
            A plain name is searched for: one clear match is installed, several are listed so you can ask the \
            owner which one. For a repository, folder or archive that holds several skills, use \
            listSkillsInSource and installSkillsFromSource instead. A call in HITL approval mode, and in any mode a \
            skill the check finds something in, waits for the owner; say so and do not retry.""")
    public String installSkill(
            @P("A skill name, or the source (slug or link) to install") String source) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (source == null || source.isBlank()) {
            return "Provide the skill source to install (a name, or a slug or link from searchSkillHub).";
        }
        SkillSource parsed = SkillSourceParser.parse(source);
        if (parsed instanceof NameSource name) {
            return installByName(name.name());
        }
        return installLocation(source.strip());
    }

    @Tool("""
            List the skills a repository folder, a repository, an archive or a gist holds, without installing \
            any. Use it before installSkillsFromSource to show the owner what is there.""")
    public String listSkillsInSource(
            @P("The repository, folder, archive or gist link or slug to look inside") String source) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (source == null || source.isBlank()) {
            return "Provide the repository, folder, archive or gist to look inside.";
        }
        List<SkillCandidate> found = skillHub.discover(source.strip());
        return "Found " + found.size() + " skill(s) in " + source.strip() + ":\n"
                + found.stream()
                        .map(c -> "- " + c.name() + (c.location() == null ? "" : " (" + c.location() + ")")
                                + (c.scripts().isEmpty() ? "" : " [" + c.scripts().size() + " script file(s)]"))
                        .collect(Collectors.joining("\n"))
                + "\nInstall some or all with installSkillsFromSource.";
    }

    @ToolAccess(AccessClass.READ)
    @ViewOf("remote skill")
    @Tool("""
            Show a skill of a source as an install would save it, without installing it. Use it when the owner \
            wants to know what a skill does, or before you suggest one.""")
    public String previewSkill(
            @P("The slug or link, as for installSkill") String source,
            @P(value = "Which skill, when the source holds several", required = false) String skill,
            @P(value = "Path of one of its scripts, to read that instead", required = false) String script) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (source == null || source.isBlank()) {
            return "Provide the slug or link of the skill to look at.";
        }
        SkillPreview preview = skillHub.preview(source.strip(), given(skill), given(script));
        String text = preview.script().map(SkillHubTool::shown).orElseGet(() -> SkillFrontmatter.render(preview.skill())
                + (preview.scripts().isEmpty() ? "" : "\nScripts: " + String.join(", ", preview.scripts())));
        String said = "Nothing was installed. " + (preview.scripts().isEmpty() ? "It has no scripts."
                : "It has " + preview.scripts().size()
                        + " script file(s), named at the end of its steps. Read them with script.")
                + standsOut(preview.findings());
        return UntrustedFrame.render("remote-skill", source.strip(), said, text, UntrustedFrame.MAX_CHARS);
    }

    /** The places only: what is written there is in the block, where the model reads it as the words of someone else. */
    private static String standsOut(List<SkillFinding> findings) {
        if (findings.isEmpty()) {
            return " The check found nothing it knows, which does not mean the skill is safe.";
        }
        return " Tell the owner what stands out before you suggest to install it: "
                + SkillHeldException.places(findings) + ".";
    }

    private static String given(String optional) {
        return optional == null || optional.isBlank() ? null : optional.strip();
    }

    private static String shown(SkillScript script) {
        String text = new String(script.content(), StandardCharsets.UTF_8);
        return text.indexOf('\0') >= 0 || text.indexOf('\ufffd') >= 0
                ? "'" + script.path() + "' is not text (" + script.content().length + " bytes)."
                : text;
    }

    @Tool("""
            Install several skills from one source (a repository, a folder, an archive or a gist) under one \
            approval. Pass the skill names from listSkillsInSource comma-separated, or 'all'. A selection \
            larger than the configured per-call cap is refused before anything is written. In HITL mode the call \
            is held until the owner approves it in chat.""")
    public String installSkillsFromSource(
            @P("The repository, folder, archive or gist link or slug") String source,
            @P("Comma-separated skill names from listSkillsInSource, or 'all'") String skills) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (source == null || source.isBlank()) {
            return "Provide the repository, folder, archive or gist to install from.";
        }
        if (skills == null || skills.isBlank()) {
            throw new IllegalArgumentException("Name the skills to install, comma-separated (from listSkillsInSource), "
                    + "or pass 'all'.");
        }
        String trimmed = source.strip();
        List<SkillCandidate> selected = SkillSelection.select(skillHub.discover(trimmed), skills, trimmed);
        SkillSelection.requireWithinCap(selected.size(), config.maxInstallsPerCall());
        String names = selected.stream().map(SkillCandidate::name).collect(Collectors.joining(", "));
        if (awaitsApproval()) {
            return "Installing " + selected.size() + " skill(s) from " + trimmed + ": " + names
                    + ". " + NOT_APPROVED;
        }
        Installs done = SkillSelection.installAll(skillHub, selected, Set.of());
        String asked = done.held().stream()
                .map(held -> flagged.ask(held.reason(), new Selected(trimmed, held.candidate())))
                .collect(Collectors.joining("\n"));
        done.requireNoFailure();
        List<String> installed = done.installed();
        if (installed.isEmpty()) {
            return asked;
        }
        String withScripts = installed.stream()
                .filter(name -> skillStore.scriptsOf(name).map(SkillScripts::installed).orElse(false))
                .collect(Collectors.joining(", "));
        return "Installed " + installed.size() + " skill(s): " + String.join(", ", installed)
                + (withScripts.isEmpty() ? ""
                        : ". Carrying scripts: " + withScripts + ". Nothing ran, and each run goes "
                                + "through runInstalledSkillScript, which waits for the owner's approval.")
                + (asked.isEmpty() ? "" : "\n" + asked);
    }

    @OutlivesTheTurn
    @Tool("""
            Install a SKILL.md the owner pasted into the chat. The text must hold a frontmatter with a name. \
            The same validation and approval apply as installSkill: in HITL mode the call is held \
            until the owner approves it in chat.""")
    public String installSkillFromText(
            @P("The full SKILL.md text, frontmatter included") String text) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (text == null || text.isBlank()) {
            return "Paste the SKILL.md text to install.";
        }
        Skill skill = SkillMarkdown.parsePasted(text, config.maxSkillBytes());
        if (awaitsApproval()) {
            return "Installing skill '" + skill.name() + "' (" + skill.description() + ") from the pasted text will "
                    + "write it to your skills. " + NOT_APPROVED;
        }
        try {
            return "Installed skill: " + skillHub.installText(text, Set.of()).name();
        } catch (SkillHeldException held) {
            return flagged.ask(held, new FromText(text));
        }
    }

    @Tool("""
            Update an installed skill from the source it was installed from, picking up the current version. \
            Skills written by you or pasted in have no recorded source and cannot be updated this way. In HITL \
            mode the call is held until the owner approves it in chat.""")
    public String updateSkill(
            @P("The exact name of an installed skill") String name) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (name == null || name.isBlank()) {
            return "Provide the exact name of the skill to update.";
        }
        String skillName = name.strip();
        SkillOrigin recorded = SkillUpdates.recordedOrigin(skillStore, skillName);
        if (awaitsApproval()) {
            return "Updating '" + skillName + "' from " + recorded.source() + " will replace its files with the "
                    + "current version there. " + NOT_APPROVED;
        }
        try {
            SkillChanges changes = SkillUpdates.refresh(skillHub, skillStore, skillName, Set.of()).changes();
            return changes.isEmpty() ? "'" + skillName + "' is already as it is at " + recorded.source() + "."
                    : "Updated skill: " + skillName + " from " + recorded.source() + " (" + changes.describe() + ")";
        } catch (SkillHeldException held) {
            return flagged.ask(held, new Update(skillName));
        }
    }

    @Tool("""
            Show where each installed skill came from (its install source and when it was installed), so the \
            owner can see what to update or remove. Skills with no recorded source were pasted or written by you.""")
    public String listSkillSources() {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        List<SkillSummary> index = skillStore.index();
        if (index.isEmpty()) {
            return "No skills in your procedural memory.";
        }
        return index.stream()
                .map(summary -> "- " + summary.name() + " - " + describeOrigin(skillStore.originOf(summary.name()))
                        + skillStore.changesSinceInstall(summary.name()).filter(changes -> !changes.isEmpty())
                                .map(changes -> "; since the install: " + changes.describe()).orElse(""))
                .collect(Collectors.joining("\n"));
    }

    @ToolAccess(AccessClass.CREATE)
    @Tool("""
            Publish one of your own skills so it can be shared: renders it to a SKILL.md under the \
            configured publish directory. This does NOT push to any registry - the owner reviews the file \
            and pushes it from the host. Honors the same HITL/YOLO approval mode as install.""")
    @ToolEgress
    public String publishSkill(
            @P("The exact name of a skill in your procedural memory to publish") String name) {
        if (!config.enabled()) {
            return "The skill hub is disabled (qlawkus.skill-hub.enabled=false).";
        }
        if (!config.publish().enabled()) {
            return "Publishing is disabled (qlawkus.skill-hub.publish.enabled=false).";
        }
        if (name == null || name.isBlank()) {
            return "Provide the exact skill name to publish.";
        }
        Optional<Skill> skill = skillStore.get(name.strip());
        if (skill.isEmpty()) {
            return "No skill named '" + name + "' was found in your procedural memory.";
        }
        if (awaitsApproval()) {
            return "Publishing '" + name + "' will write its SKILL.md to " + config.publish().dir()
                    + ". " + NOT_APPROVED;
        }
        try {
            Path written = skillHub.publish(skill.get());
            return "Published skill '" + name + "' to " + written + ". Review and push it from the host.";
        } catch (RuntimeException e) {
            Log.warnf(e, "publishSkill failed for '%s'", name);
            return "Publish failed for '" + name + "': " + e.getMessage();
        }
    }

    private boolean awaitsApproval() {
        return config.approvalMode() == ApprovalMode.HITL && !ApprovedExecution.active();
    }

    private String installByName(String name) {
        List<SkillRef> hits = skillHub.search(name, config.maxResults());
        if (hits.isEmpty()) {
            throw new IllegalStateException("No skill named '" + name + "' in the registry or on the well-known hosts. "
                    + "Try searchSkillHub with other words, or paste a link to the skill's SKILL.md.");
        }
        Optional<SkillRef> chosen = clearMatch(hits, name);
        if (chosen.isEmpty()) {
            return "Several skills match '" + name + "'. Ask the owner which one, then call installSkill with that "
                    + "skill's source:\n" + formatHits(hits);
        }
        return installLocation(chosen.get().source());
    }

    /** The only hit, or the one hit whose name is exactly the query; several other matches are not clear. */
    private static Optional<SkillRef> clearMatch(List<SkillRef> hits, String name) {
        if (hits.size() == 1) {
            return Optional.of(hits.get(0));
        }
        List<SkillRef> exact = hits.stream()
                .filter(hit -> hit.name() != null && hit.name().equalsIgnoreCase(name))
                .toList();
        return exact.size() == 1 ? Optional.of(exact.get(0)) : Optional.empty();
    }

    private String installLocation(String source) {
        if (awaitsApproval()) {
            return "Installing '" + source + "' will download a SKILL.md, and any scripts it carries, from the "
                    + "internet and add them to your skills. " + NOT_APPROVED;
        }
        try {
            Skill saved = skillHub.install(source);
            return "Installed skill: " + saved.name() + scriptNote(saved.name());
        } catch (SkillHeldException held) {
            return flagged.ask(held, new FromSource(source));
        }
    }

    /**
     * Says that an installed skill carries scripts and how they run, so the owner and the model both know
     * the install did not run anything and that running one waits for the owner.
     */
    private String scriptNote(String skill) {
        boolean installedScripts = skillStore.scriptsOf(skill).map(SkillScripts::installed).orElse(false);
        return installedScripts
                ? ". It carries scripts: nothing ran, and each run goes through runInstalledSkillScript, which waits "
                        + "for the owner's approval."
                : "";
    }

    private static String formatHits(List<SkillRef> hits) {
        return hits.stream()
                .map(h -> "- " + h.name() + " (source: " + h.source() + ") - " + h.description())
                .collect(Collectors.joining("\n"));
    }

    private static String describeOrigin(Optional<SkillOrigin> origin) {
        if (origin.isEmpty()) {
            return "no recorded source (pasted or written by you)";
        }
        SkillOrigin recorded = origin.get();
        String folder = recorded.candidate() == null ? "" : " (skill '" + recorded.candidate() + "')";
        return "from " + recorded.source() + folder + ", installed " + Instant.ofEpochMilli(recorded.installedEpochMs());
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return SkillHubSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return SkillHubSummaries.TABLE.describe(toolName, arguments, language);
    }
}
