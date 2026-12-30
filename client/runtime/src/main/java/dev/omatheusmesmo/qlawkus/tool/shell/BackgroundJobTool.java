package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.dto.JobOutput;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolEgress;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;
import tools.jackson.databind.JsonNode;

/**
 * Runs long commands, such as a build or a test run, in the background: {@code startJob} returns at once with an id,
 * and the agent comes back to read the status and the output when it needs them, instead of waiting inside one
 * turn for a command that outlasts the shell limit.
 *
 * <p>
 * A job is the shell command run another way, so it answers to the same rules: the owner's decisions about
 * {@code runCommand} also hold for {@code startJob} ({@code ToolGates}), and the work is done by {@link JobRegistry},
 * which applies the command filter, the workspace confinement, the run-as launcher and the redaction of
 * {@link ShellTool}. A job belongs to the conversation of the turn that started it.
 */
@QlawTool
public class BackgroundJobTool implements ApprovalSummary, FollowUpTools {

    private static final Set<String> FOLLOW_UPS = Set.of("jobStatus", "jobOutput", "stopJob");

    private final JobRegistry jobs;
    private final AgentDeliveryContext delivery;

    @Inject
    public BackgroundJobTool(JobRegistry jobs, AgentDeliveryContext delivery) {
        this.jobs = jobs;
        this.delivery = delivery;
    }

    @Override
    public Set<String> followUps() {
        return FOLLOW_UPS;
    }

    @Override
    public boolean hasSubject(String toolName, String conversation) {
        return jobs.hasJobs(conversation);
    }

    @Tool("Start a shell command as a background job and return at once with its id, instead of waiting for it. "
            + "Use it for builds, test runs and anything that can take longer than the shell limit; the command "
            + "keeps running after this turn ends. Come back with jobStatus and jobOutput, and do not poll in a "
            + "loop: read the output when you need it. Parameters: command (required), workdir (optional, inside "
            + "the workspace), label (a short name to recognise the job).")
    @ToolAccess(AccessClass.EXECUTE)
    public JobInfo startJob(
            @P("The shell command to run in the background") String command,
            @P(value = "Working directory inside the workspace; omit it to run in the workspace", required = false) String workdir,
            @P(value = "A short name for the job", required = false) String label) {
        AgentDeliveryContext.Snapshot origin = delivery.snapshot();
        JobInfo started = jobs.start(origin.memoryId(), command, workdir, label, origin.providerId(), origin.chatId());
        if ("refused".equals(started.state())) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
        }
        return started;
    }

    @Tool("Say where a background job stands: running, exited (with the exit code), killed or timed_out, with the "
            + "time it has run and the size of its output so far.")
    @ToolAccess(AccessClass.READ)
    public JobInfo jobStatus(@P("The id startJob returned") String id) {
        return jobs.status(delivery.memoryId(), id);
    }

    @ViewOf("background job")
    @Tool("Read a slice of a background job's output (standard output and standard error together, secrets masked). "
            + "Without fromOffset it returns the tail. The result carries nextOffset: pass it as fromOffset to "
            + "continue where you stopped. maxBytes bounds the slice.")
    @ToolAccess(AccessClass.READ)
    public JobOutput jobOutput(
            @P("The id startJob returned") String id,
            @P(value = "Byte offset to read from; omit it to read the tail", required = false) Long fromOffset,
            @P(value = "Largest slice to return, in bytes", required = false) Integer maxBytes) {
        return jobs.output(delivery.memoryId(), id, fromOffset, maxBytes);
    }

    @Tool("Stop a background job and every process it started. A job that already ended keeps its outcome.")
    @ToolAccess(AccessClass.EXECUTE)
    @ToolEgress(false)
    public JobInfo stopJob(@P("The id startJob returned") String id) {
        return jobs.stop(delivery.memoryId(), id);
    }

    @Tool("List the background jobs of this conversation, running and recently finished.")
    @ToolAccess(AccessClass.READ)
    public List<JobInfo> listJobs() {
        return jobs.list(delivery.memoryId());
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
