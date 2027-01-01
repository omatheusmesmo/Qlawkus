package dev.omatheusmesmo.qlawkus.tool.shell;

import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.dto.VerificationResult;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;

/**
 * Runs the owner's verification command of a workspace project through {@link ShellTool}, so the command filter,
 * the confinement, the run-as launcher, the redaction and the audit log are the shell's.
 */
@QlawTool
public class ProjectVerificationTool implements ConditionalTool {

    private static final String TIMED_OUT = "[Command timed out after ";

    private final ProjectVerifications verifications;
    private final ShellTool shell;

    @Inject
    public ProjectVerificationTool(ProjectVerifications verifications, @QlawTool ShellTool shell) {
        this.verifications = verifications;
        this.shell = shell;
    }

    @Override
    public boolean isUsable() {
        return verifications.configured();
    }

    @Tool("Run the owner's tests or build for a workspace project, after changing its files and before saying the "
            + "work is done. An unknown project returns the configured ones.")
    @ToolAccess(AccessClass.EXECUTE)
    public VerificationResult verifyProject(@P("Project directory, relative to the workspace") String project) {
        var target = verifications.find(project);
        if (target.isEmpty()) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return new VerificationResult(project, "", "unknown_project", -1, 0,
                    "Configured projects: " + String.join(", ", verifications.names()));
        }
        var found = target.get();
        var run = shell.runCommand(found.command(), found.directory(),
                Math.toIntExact(Math.max(1, found.timeout().toSeconds())));
        boolean timedOut = run.exitCode() == -1 && run.stderr().contains(TIMED_OUT);
        String outcome;
        if (timedOut) {
            outcome = "timed_out";
        } else if (run.exitCode() < 0) {
            outcome = "not_run";
        } else {
            outcome = run.exitCode() == 0 ? "passed" : "failed";
        }
        if (!outcome.equals("not_run")) {
            verifications.record(found, run.exitCode(), timedOut);
        }
        return new VerificationResult(found.directory(), verifications.redact(found.command()), outcome,
                run.exitCode(), run.durationMs(), verifications.summary(run.stdout(), run.stderr()));
    }
}
