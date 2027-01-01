package dev.omatheusmesmo.qlawkus.agent;

import java.util.function.BiFunction;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.plan.PlanMode;
import dev.omatheusmesmo.qlawkus.tool.ToolSuccesses;
import io.quarkiverse.langchain4j.runtime.tool.QuarkusToolExecutor;

/**
 * Restores the streamed turn's context around the tools declared on {@code @RegisterAiService(tools = ...)}.
 * Those run through quarkus-langchain4j's own executor, which the {@code GuardedToolExecutors} decorators
 * never see, so this wrapper is the seam for them. It is the only extension point that executor exposes,
 * and it is consulted for every tool call, so the context is looked up per call by conversation and is a
 * no-op for a turn that did not stream. For the same reason it is where a successful call of these tools is announced.
 */
@ApplicationScoped
public class StreamedToolWrapper implements QuarkusToolExecutor.Wrapper {

    private final StreamedToolContext streamed;
    private final ToolSuccesses successes;
    private final PlanMode planMode;

    @Inject
    public StreamedToolWrapper(StreamedToolContext streamed, ToolSuccesses successes, PlanMode planMode) {
        this.streamed = streamed;
        this.successes = successes;
        this.planMode = planMode;
    }

    public StreamedToolWrapper(StreamedToolContext streamed, ToolSuccesses successes) {
        this(streamed, successes, null);
    }

    @Override
    public ToolExecutionResult wrap(ToolExecutionRequest request, InvocationContext context,
            BiFunction<ToolExecutionRequest, InvocationContext, ToolExecutionResult> next,
            QuarkusToolExecutor executor) {
        try (StreamedToolContext.Entered ignored = streamed.enter(context.chatMemoryId())) {
            if (planMode != null && planMode.isServiceTool(request.name())) {
                planMode.rememberServiceExecutor(request.name(), executor);
                if (planMode.shouldRecord(request.name(), context.chatMemoryId())) {
                    String notice = planMode.record(context.chatMemoryId(), request.name(), request.arguments());
                    return ToolExecutionResult.builder().resultText(notice).build();
                }
            }
            ToolExecutionResult result;
            boolean worked;
            ToolOutcome outcome;
            try (ToolCallOutcome scope = ToolCallOutcome.open()) {
                result = next.apply(request, context);
                worked = !result.isError() && scope.reported().filter(reported -> reported != ToolOutcome.OK).isEmpty();
                outcome = worked ? ToolOutcome.OK : scope.reported().orElse(ToolOutcome.ERROR);
            }
            ToolCallOutcome.notifyObserver(outcome);
            if (worked) {
                successes.announce(request.name());
            }
            return result;
        }
    }
}
