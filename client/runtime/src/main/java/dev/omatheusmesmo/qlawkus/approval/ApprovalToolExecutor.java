package dev.omatheusmesmo.qlawkus.approval;

import java.util.function.Predicate;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;

/**
 * Stands between the model's call and a named tool. A tool the owner has put under approval is never
 * run from here: the call is recorded as pending and the model is told so. So is a single call the
 * {@link CallHold} holds for its arguments. Any other call passes straight through to the executor it wraps.
 *
 * <p>
 * Both interface methods are overridden, for the reason given on {@code MeteredToolExecutor}.
 */
public final class ApprovalToolExecutor implements ToolExecutor {

    private final String toolName;
    private final ToolExecutor delegate;
    private final Predicate<String> requiresApproval;
    private final CallHold hold;
    private final ApprovalGate gate;
    private final AgentDeliveryContext delivery;

    /** Says whether one call, for its arguments, waits for the owner although its tool does not. */
    @FunctionalInterface
    public interface CallHold {

        CallHold NONE = (toolName, arguments, memoryId) -> false;

        boolean holds(String toolName, String arguments, Object memoryId);

        /** The arguments to queue for a call that waits. See {@link SettlesArguments}. */
        default String settle(String toolName, String arguments, String memoryId) {
            return arguments;
        }
    }

    public ApprovalToolExecutor(String toolName, ToolExecutor delegate, Predicate<String> requiresApproval,
            ApprovalGate gate, AgentDeliveryContext delivery) {
        this(toolName, delegate, requiresApproval, CallHold.NONE, gate, delivery);
    }

    public ApprovalToolExecutor(String toolName, ToolExecutor delegate, Predicate<String> requiresApproval,
            CallHold hold, ApprovalGate gate, AgentDeliveryContext delivery) {
        this.toolName = toolName;
        this.delegate = delegate;
        this.requiresApproval = requiresApproval;
        this.hold = hold;
        this.gate = gate;
        this.delivery = delivery;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        if (!waits(request, memoryId)) {
            return delegate.execute(request, memoryId);
        }
        return queue(request, asText(memoryId));
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        if (!waits(request, context == null ? null : context.chatMemoryId())) {
            return delegate.executeWithContext(request, context);
        }
        String memoryId = context == null ? null : asText(context.chatMemoryId());
        return ToolExecutionResult.builder().resultText(queue(request, memoryId)).build();
    }

    private String queue(ToolExecutionRequest request, String memoryId) {
        String settled;
        try {
            settled = hold.settle(toolName, request.arguments(), memoryId);
        } catch (IllegalArgumentException refused) {
            UnattendedHolds.clear();
            ToolCallOutcome.report(ToolOutcome.ERROR);
            return "Error: " + refused.getMessage() + ".";
        }
        return gate.requestApproval(toolName, settled, memoryId, delivery.snapshot());
    }

    private boolean waits(ToolExecutionRequest request, Object memoryId) {
        return requiresApproval.test(toolName) || hold.holds(toolName, request.arguments(), memoryId);
    }

    private static String asText(Object memoryId) {
        return memoryId == null ? null : memoryId.toString();
    }
}
