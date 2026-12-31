package dev.omatheusmesmo.qlawkus.tool.shell;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.config.SkillScriptsConfig;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillUses;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import tools.jackson.databind.JsonNode;

/**
 * Runs a script that ships in a skill's {@code scripts/} folder. The script runs through
 * {@link ShellTool#runCommand}, so the command filter, the child environment (which withholds the
 * agent's secrets), output redaction and caps, the process limit and the audit log all apply as they do
 * to any shell command.
 *
 * <p>
 * Two tools exist because the owner's approval is decided per tool name: scripts of the agent's own
 * skills run at once, scripts a Skill Hub install wrote wait for the owner on every call. Each tool
 * refuses the other kind, so the approval cannot be skipped by picking the other name.
 */
@QlawTool
public class SkillScriptTool implements ApprovalSummary, FollowUpTools {

    public static final String OWN_TOOL = "runSkillScript";

    public static final String INSTALLED_TOOL = "runInstalledSkillScript";

    public static final String SHELL_TOOL = "runCommand";

    private static final Set<String> FOLLOW_UPS = Set.of(OWN_TOOL, INSTALLED_TOOL);

    static final int MAX_ARGUMENTS = 32;

    static final int MAX_ARGUMENT_LENGTH = 4096;

    private final SkillStore skills;
    private final SkillScriptsConfig config;
    private final ShellTool shell;
    private final SkillUses uses;

    @Inject
    public SkillScriptTool(SkillStore skills, SkillScriptsConfig config, @QlawTool ShellTool shell, SkillUses uses) {
        this.skills = skills;
        this.config = config;
        this.shell = shell;
        this.uses = uses;
    }

    @Override
    public Set<String> followUps() {
        return FOLLOW_UPS;
    }

    @Override
    public boolean hasSubject(String toolName, String conversation) {
        return !skills.isEmpty();
    }

    @Tool("Run a script from the scripts folder of one of your own skills (the skill's instructions say which). "
            + "Read it first with viewSkill when you have not seen it. Scripts of a skill installed from the hub "
            + "need runInstalledSkillScript instead.")
    public CommandResult runSkillScript(@P("The exact skill name") String skill,
            @P("Path of the script inside the skill's scripts folder") String script,
            @P(value = "Arguments for the script", required = false) List<String> args,
            @P(value = "Seconds, lowered to the configured maximum", required = false) Integer timeoutSeconds) {
        return run(skill, script, args, timeoutSeconds, false);
    }

    @Tool("Run a script from the scripts folder of a skill that was installed from the skill hub. The owner is "
            + "asked to approve every call, and the script runs only after they do. Read it first with viewSkill "
            + "and tell the owner what it does.")
    public CommandResult runInstalledSkillScript(@P("The exact skill name") String skill,
            @P("Path of the script inside the skill's scripts folder") String script,
            @P(value = "Arguments for the script", required = false) List<String> args,
            @P(value = "Seconds, lowered to the configured maximum", required = false) Integer timeoutSeconds) {
        return run(skill, script, args, timeoutSeconds, true);
    }

    private CommandResult run(String skill, String script, List<String> args, Integer timeoutSeconds,
            boolean installedTool) {
        if (!config.enabled()) {
            return refused("Skill scripts are disabled (qlawkus.skill-scripts.enabled=false).");
        }
        if (ShellTool.IS_WINDOWS) {
            return refused("Skill scripts need a POSIX shell and are not supported on Windows.");
        }
        if (skill == null || skill.isBlank() || script == null || script.isBlank()) {
            return refused("Give the exact skill name and the script path inside its scripts folder.");
        }
        Optional<SkillScripts> found = skills.scriptsOf(skill.strip());
        if (found.isEmpty()) {
            return refused("The skill '" + skill + "' has no scripts folder. Check the skill's instructions.");
        }
        SkillScripts scripts = found.get();
        if (scripts.installed() && !installedTool) {
            return refused("The scripts of '" + skill + "' were installed from the skill hub. Use "
                    + INSTALLED_TOOL + "; the owner approves each run.");
        }
        if (!scripts.installed() && installedTool) {
            return refused("The scripts of '" + skill + "' are not from the skill hub. Use " + OWN_TOOL + ".");
        }
        Path target;
        try {
            target = scripts.resolve(script.strip());
        } catch (IllegalArgumentException e) {
            return refused(e.getMessage());
        }
        if (scripts.installed()) {
            Optional<String> changed = changedSinceInstall(skill.strip(), scripts, target);
            if (changed.isPresent()) {
                return refused(changed.get());
            }
        }
        List<String> arguments = args == null ? List.of() : args;
        if (arguments.size() > MAX_ARGUMENTS
                || arguments.stream().anyMatch(argument -> argument == null || argument.length() > MAX_ARGUMENT_LENGTH)) {
            return refused("Pass at most " + MAX_ARGUMENTS + " arguments of " + MAX_ARGUMENT_LENGTH
                    + " characters each.");
        }
        CommandResult result = shell.runCommand(command(target, arguments), null, timeout(timeoutSeconds));
        if (result.exitCode() != ShellTool.SECURITY_BLOCK_EXIT_CODE) {
            uses.recordScriptRun(skill.strip());
        }
        return explainRunAsDenial(result);
    }

    /** Any changed script stops the run and not only the one that is asked for, because one can load another. */
    private Optional<String> changedSinceInstall(String skill, SkillScripts scripts, Path target) {
        String asked = SkillStore.SCRIPTS + scripts.relative(target);
        return skills.changesSinceInstall(skill)
                .filter(changes -> changes.added().contains(asked)
                        || changes.changed().stream().anyMatch(file -> file.startsWith(SkillStore.SCRIPTS)))
                .map(changes -> "Nothing was run, because the scripts of '" + skill + "' are not the ones that were installed: "
                        + changes.describe() + ". Tell the owner, who can accept the files as they are or update the skill in "
                        + "the console, on the page that installs skills.");
    }

    /**
     * Skill scripts live in the agent's private state directory. With {@code qlawkus.shell.run-as} set the
     * command runs as another user that cannot read there, so a refusal to execute the file is explained
     * instead of left as a bare permission error.
     */
    private CommandResult explainRunAsDenial(CommandResult result) {
        boolean notExecutable = result.exitCode() == 126 || result.exitCode() == 127;
        if (!shell.runAsEnabled() || !notExecutable) {
            return result;
        }
        String hint = "\n[qlawkus.shell.run-as is set: the script runs as another user that cannot read the "
                + "agent's state directory. Keep scripts meant to be run in the workspace, or unset run-as.]";
        return new CommandResult(result.stdout(), result.stderr() + hint, result.exitCode(), result.durationMs(),
                result.truncated());
    }

    static String command(Path script, List<String> args) {
        return Stream.concat(Stream.of(script.toString()), args.stream())
                .map(SkillScriptTool::quote).collect(Collectors.joining(" "));
    }

    static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private int timeout(Integer requested) {
        int limit = (int) Math.max(1, config.timeout().toSeconds());
        return requested == null || requested < 1 ? limit : Math.min(requested, limit);
    }

    private static CommandResult refused(String message) {
        return new CommandResult("", message, ShellTool.SECURITY_BLOCK_EXIT_CODE, 0, false);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return ShellSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return ShellSummaries.TABLE.describe(toolName, arguments, language);
    }
}
