package dev.omatheusmesmo.qlawkus.tool;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;

/**
 * Stands in front of a contributed tool inside an unattended conversation. A contributed tool has no
 * approval gate, because a decision can only resume a {@code @QlawTool} executor, so a call that would have
 * to wait for the owner is refused instead of run.
 */
final class WaitingContributedExecutor implements ToolExecutor {

    static final String REFUSAL = "Not run: this tool needs the owner's approval and cannot ask for it here. "
            + "Say in your reply what you would have done.";

    private final String toolName;
    private final ToolExecutor delegate;
    private final ApprovalPolicy policy;

    WaitingContributedExecutor(String toolName, ToolExecutor delegate, ApprovalPolicy policy) {
        this.toolName = toolName;
        this.delegate = delegate;
        this.policy = policy;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        if (waits()) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return REFUSAL;
        }
        return delegate.execute(request, memoryId);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        if (waits()) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return ToolExecutionResult.builder().resultText(REFUSAL).build();
        }
        return delegate.executeWithContext(request, context);
    }

    private boolean waits() {
        return policy != null && policy.requires(toolName);
    }
}
