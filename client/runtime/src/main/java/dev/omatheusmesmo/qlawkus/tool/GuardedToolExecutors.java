package dev.omatheusmesmo.qlawkus.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.approval.ApprovalToolExecutor;
import dev.omatheusmesmo.qlawkus.approval.CallHolds;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryAlarm;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryToolExecutor;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.MeteredToolExecutor;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrantCoverage;
import dev.omatheusmesmo.qlawkus.plan.PlanMode;
import dev.omatheusmesmo.qlawkus.plan.PlanToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.quarantine.QuarantineToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.quarantine.ToolQuarantine;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuard;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuardToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.shell.FileTool;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tracing.TracedToolExecutor;
import io.opentelemetry.api.trace.Tracer;

/**
 * Puts the rules every tool call goes through around the executor of a tool:
 * {@code Traced(Metered(ContextBridging(Veto(Canary(BoundaryNotes(Plan(ApprovalGate(Quarantine(Default)))))))))}.
 *
 * <p>
 * The veto refuses every call of a conversation whose work is over (a cancelled crew worker), before the gate can queue
 * a request. A call that carries the planted secret is refused next, for the same reason. The gate sits under the bridge
 * because it reads the delivery values the bridge restores on the streaming path, and under the meters so a gated call is
 * still counted and traced as the call the model made, even though it does not run. The quarantine sits under the gate so that
 * a call the owner refused, or that is still waiting, never
 * counts as the tool failing. Tools an external contributor supplies go through the same rules, and an approved call is
 * resumed by asking the contributors again for the executor of that name.
 */
@ApplicationScoped
public class GuardedToolExecutors {

    @ConfigProperty(name = "quarkus.langchain4j.tracing.include-tool-arguments", defaultValue = "false")
    boolean includeToolArguments;

    @ConfigProperty(name = "quarkus.langchain4j.tracing.include-tool-result", defaultValue = "false")
    boolean includeToolResult;

    private final AgentMeters meters;
    private final StreamedToolContext streamedTools;
    private final SecretRedactor redactor;
    private final ToolQuarantine quarantine;
    private final RereadGuard rereads;
    private final ApprovalGate approvals;
    private final ApprovalPolicy approvalPolicy;
    private final TemporaryGrantCoverage grants;
    private final CallHolds holds;
    private final AgentDeliveryContext delivery;
    private final Instance<ToolCallVeto> vetoes;
    private final Instance<BoundaryNotes> notes;
    private final Instance<Tracer> tracer;
    private final CanaryAlarm canary;
    private final ToolSuccesses successes;
    private final PlanMode planMode;

    @Inject
    public GuardedToolExecutors(AgentMeters meters, StreamedToolContext streamedTools, SecretRedactor redactor,
            ToolQuarantine quarantine, RereadGuard rereads, ApprovalGate approvals, ApprovalPolicy approvalPolicy,
            TemporaryGrantCoverage grants, CallHolds holds, AgentDeliveryContext delivery, Instance<ToolCallVeto> vetoes,
            Instance<BoundaryNotes> notes, Instance<Tracer> tracer,
            CanaryAlarm canary, ToolSuccesses successes, PlanMode planMode) {
        this.successes = successes;
        this.planMode = planMode;
        this.grants = grants;
        this.meters = meters;
        this.streamedTools = streamedTools;
        this.redactor = redactor;
        this.quarantine = quarantine;
        this.rereads = rereads;
        this.approvals = approvals;
        this.approvalPolicy = approvalPolicy;
        this.holds = holds;
        this.delivery = delivery;
        this.vetoes = vetoes;
        this.notes = notes;
        this.tracer = tracer;
        this.canary = canary;
    }

    public GuardedToolExecutors(AgentMeters meters, StreamedToolContext streamedTools, SecretRedactor redactor,
            ToolQuarantine quarantine, RereadGuard rereads, ApprovalGate approvals, ApprovalPolicy approvalPolicy,
            TemporaryGrantCoverage grants, CallHolds holds, AgentDeliveryContext delivery, Instance<ToolCallVeto> vetoes,
            Instance<BoundaryNotes> notes, Instance<Tracer> tracer,
            CanaryAlarm canary, ToolSuccesses successes) {
        this(meters, streamedTools, redactor, quarantine, rereads, approvals, approvalPolicy, grants, holds, delivery,
                vetoes, notes, tracer, canary, successes, null);
    }

    /**
     * The executor the model's calls go to. The arguments and the result reach the trace only when
     * {@code capturePayload} and the switches of the tracing extension both allow it.
     */
    ToolExecutor guarded(String name, ToolExecutor invoker, boolean capturePayload) {
        ToolExecutor noted = wrapNotes(plan(name, gated(name, invoker)));
        ToolExecutor bridged = new ContextBridgingToolExecutor(
                new VetoableToolExecutor(new CanaryToolExecutor(name, noted, canary), vetoes, delivery),
                streamedTools);
        return traced(name, new MeteredToolExecutor(name, bridged, meters, redactor, successes::announce),
                capturePayload);
    }

    /**
     * {@code readFile} with a {@link RereadGuardToolExecutor} directly around its default executor, so the file is read
     * and every other rule applies before a pointer can replace the text; any other tool as it is.
     */
    ToolExecutor withoutRereads(Object tool, String name, ToolExecutor invoker) {
        return rereads != null && rereads.enabled() && tool instanceof FileTool && name.equals(FileTool.READ_FILE)
                ? new RereadGuardToolExecutor(invoker, rereads)
                : invoker;
    }

    private ToolExecutor plan(String name, ToolExecutor delegate) {
        return planMode == null ? delegate : new PlanToolExecutor(name, delegate, planMode);
    }

    private ToolExecutor gated(String name, ToolExecutor invoker) {
        ToolExecutor watched = quarantine == null ? invoker : new QuarantineToolExecutor(name, invoker, quarantine);
        ApprovalToolExecutor.CallHold hold = holds == null ? ApprovalToolExecutor.CallHold.NONE : holds;
        return new ApprovalToolExecutor(name, watched, approvalPolicy::waitFor, hold, grants, approvals, delivery);
    }

    private ToolExecutor wrapNotes(ToolExecutor executor) {
        return notes == null || notes.isUnsatisfied() ? executor : new BoundaryNoteToolExecutor(executor, notes);
    }

    /**
     * Wraps the executor in a span when a tracer exists, which is exactly when the
     * {@code observability} capability is selected. The argument and result switches are upstream's
     * own for local tools. External contributions never capture payloads, even when those switches
     * are enabled.
     */
    private ToolExecutor traced(String name, ToolExecutor executor, boolean capturePayload) {
        if (!tracer.isResolvable()) {
            return executor;
        }
        return new TracedToolExecutor(name, executor, tracer.get(),
                capturePayload && includeToolArguments, capturePayload && includeToolResult);
    }
}
