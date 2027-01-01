package dev.omatheusmesmo.qlawkus.plan;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;

/**
 * Intercepts non-read tool calls while plan mode is on for a conversation. It sits above {@code ApprovalToolExecutor}
 * so recorded calls never open an approval card or consume a {@code DoubtHold} flag.
 */
public final class PlanToolExecutor implements ToolExecutor {

    private final String toolName;
    private final ToolExecutor delegate;
    private final PlanMode planMode;

    public PlanToolExecutor(String toolName, ToolExecutor delegate, PlanMode planMode) {
        this.toolName = toolName;
        this.delegate = delegate;
        this.planMode = planMode;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        if (planMode.shouldRecord(toolName, memoryId)) {
            ToolCallOutcome.report(ToolOutcome.HELD);
            return planMode.record(memoryId, toolName, request.arguments());
        }
        return delegate.execute(request, memoryId);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        Object memoryId = context == null ? null : context.chatMemoryId();
        if (planMode.shouldRecord(toolName, memoryId)) {
            ToolCallOutcome.report(ToolOutcome.HELD);
            return ToolExecutionResult.builder()
                    .resultText(planMode.record(memoryId, toolName, request.arguments()))
                    .build();
        }
        return delegate.executeWithContext(request, context);
    }
}
