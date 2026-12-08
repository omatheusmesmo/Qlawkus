package dev.omatheusmesmo.qlawkus.tool;

import java.util.Optional;

import jakarta.enterprise.inject.Instance;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;

/**
 * Asks every {@link ToolCallVeto} before the call runs and returns the first refusal instead of running it.
 * It sits under the context bridge, so the delivery context names the caller's conversation on both paths.
 */
final class VetoableToolExecutor implements ToolExecutor {

    private final ToolExecutor delegate;
    private final Instance<ToolCallVeto> vetoes;
    private final AgentDeliveryContext delivery;

    VetoableToolExecutor(ToolExecutor delegate, Instance<ToolCallVeto> vetoes, AgentDeliveryContext delivery) {
        this.delegate = delegate;
        this.vetoes = vetoes;
        this.delivery = delivery;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        return refusal().orElseGet(() -> delegate.execute(request, memoryId));
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        Optional<String> refusal = refusal();
        return refusal.isPresent() ? ToolExecutionResult.builder().resultText(refusal.get()).build()
                : delegate.executeWithContext(request, context);
    }

    private Optional<String> refusal() {
        if (vetoes == null || vetoes.isUnsatisfied() || delivery == null) {
            return Optional.empty();
        }
        String memoryId = delivery.memoryId();
        for (ToolCallVeto veto : vetoes) {
            Optional<String> refusal = veto.refusal(memoryId);
            if (refusal.isPresent()) {
                ToolCallOutcome.report(ToolOutcome.REFUSED);
                return refusal;
            }
        }
        return Optional.empty();
    }
}
