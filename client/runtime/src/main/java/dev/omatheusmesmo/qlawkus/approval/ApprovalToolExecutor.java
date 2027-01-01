package dev.omatheusmesmo.qlawkus.approval;

import java.util.function.Function;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrantCoverage;

/**
 * Stands between the model's call and a named tool. A tool the owner has put under approval is never
 * run from here: the call is recorded as pending and the model is told so. So is a single call the
 * {@link CallHold} holds for its arguments. Any other call passes straight through to the executor it wraps.
 *
 * <p>
 * A call that waits only for a rule the owner set runs without a card while a temporary grant covers its tool in
 * its conversation. A guard never runs under a grant, and neither does a call a hold holds.
 *
 * <p>
 * Both interface methods are overridden, for the reason given on {@code MeteredToolExecutor}.
 */
public final class ApprovalToolExecutor implements ToolExecutor {

    private final String toolName;
    private final ToolExecutor delegate;
    private final Function<String, ApprovalPolicy.Wait> rule;
    private final CallHold hold;
    private final TemporaryGrantCoverage grants;
    private final ApprovalGate gate;
    private final AgentDeliveryContext delivery;

    /** Says whether one call, for its arguments, waits for the owner although its tool does not. */
    @FunctionalInterface
    public interface CallHold {

        CallHold NONE = (toolName, arguments, memoryId) -> false;

        boolean holds(String toolName, String arguments, Object memoryId);

        /** Attaches a hold note to a call already held by a guard, without running other guards. */
        default void noteAlreadyHeld(String toolName, String arguments, Object memoryId) {
        }

        /** The arguments to queue for a call that waits. See {@link SettlesArguments}. */
        default String settle(String toolName, String arguments, String memoryId) {
            return arguments;
        }
    }

    public ApprovalToolExecutor(String toolName, ToolExecutor delegate, Function<String, ApprovalPolicy.Wait> rule,
            CallHold hold, TemporaryGrantCoverage grants, ApprovalGate gate, AgentDeliveryContext delivery) {
        this.toolName = toolName;
        this.delegate = delegate;
        this.rule = rule;
        this.hold = hold;
        this.grants = grants;
        this.gate = gate;
        this.delivery = delivery;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        ApprovalPolicy.Wait wait = waitFor(request, memoryId);
        if (!wait.waits()) {
            return delegate.execute(request, memoryId);
        }
        return queue(request, asText(memoryId), wait);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        Object memoryId = context == null ? null : context.chatMemoryId();
        ApprovalPolicy.Wait wait = waitFor(request, memoryId);
        if (!wait.waits()) {
            return delegate.executeWithContext(request, context);
        }
        return ToolExecutionResult.builder().resultText(queue(request, asText(memoryId), wait)).build();
    }

    private String queue(ToolExecutionRequest request, String memoryId, ApprovalPolicy.Wait wait) {
        String settled;
        try {
            settled = hold.settle(toolName, request.arguments(), memoryId);
        } catch (IllegalArgumentException refused) {
            UnattendedHolds.clear();
            ToolCallOutcome.report(ToolOutcome.ERROR);
            return "Error: " + refused.getMessage() + ".";
        }
        return gate.requestApproval(toolName, settled, memoryId, delivery.snapshot(),
                wait == ApprovalPolicy.Wait.OWNER_RULE);
    }

    /** The guards first, so that a grant is only asked about a call that waits for nothing but a rule of the owner. */
    private ApprovalPolicy.Wait waitFor(ToolExecutionRequest request, Object memoryId) {
        ApprovalPolicy.Wait wait = rule.apply(toolName);
        if (wait == ApprovalPolicy.Wait.GUARD) {
            hold.noteAlreadyHeld(toolName, request.arguments(), memoryId);
            return ApprovalPolicy.Wait.GUARD;
        }
        if (hold.holds(toolName, request.arguments(), memoryId)) {
            return ApprovalPolicy.Wait.GUARD;
        }
        return wait == ApprovalPolicy.Wait.OWNER_RULE && grants.covers(toolName, asText(memoryId))
                ? ApprovalPolicy.Wait.NONE
                : wait;
    }

    private static String asText(Object memoryId) {
        return memoryId == null ? null : memoryId.toString();
    }
}
