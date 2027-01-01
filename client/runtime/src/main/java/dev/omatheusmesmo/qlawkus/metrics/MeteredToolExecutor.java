package dev.omatheusmesmo.qlawkus.metrics;

import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.jboss.logmanager.MDC;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;

/**
 * Times one tool, records how the call ended as a {@link ToolOutcome}, tagged by tool name, and writes one
 * line per call with its name, duration and outcome. Arguments and results never reach the line. A call that throws is the
 * one exception to the INFO level: its line is a WARN that also names the root cause class and a bounded,
 * redacted message, so the line an operator reads is this one and not the framework's separate error.
 *
 * <p>
 * Per-tool rather than aggregate on purpose: with roughly eleven tool integrations, an aggregate
 * error rate tells the owner something is broken without saying which, which is the least useful
 * shape for the metric to take.
 *
 * <p>
 * Both interface methods are overridden. {@code DefaultToolExecutor} implements each of them
 * separately, so inheriting the interface default here would quietly route the richer
 * {@code executeWithContext} path through plain {@code execute} and discard the structured result.
 *
 * <p>
 * This decorator is applied in {@code GuardedToolExecutors}, which is the only seam available:
 * {@code QlawToolProvider} calls {@code ClientProxy.unwrap} before building each executor, so tool calls never cross
 * a CDI proxy and no interceptor, including the project's own {@code @Logged}, can observe them. It is
 * also where the {@code tool} MDC key is set for the call. The turn's own list of tools comes from the
 * AI service's tool event instead ({@code AgentTurnToolObserver}), which also sees the tools declared on
 * the service.
 */
public class MeteredToolExecutor implements ToolExecutor {

    private static final String TOOL_KEY = "tool";

    private final String toolName;
    private final ToolExecutor delegate;
    private final AgentMeters meters;
    private final SecretRedactor redactor;
    private final Consumer<String> onSuccess;

    public MeteredToolExecutor(String toolName, ToolExecutor delegate, AgentMeters meters,
            SecretRedactor redactor) {
        this(toolName, delegate, meters, redactor, tool -> {
        });
    }

    /** @param onSuccess given the name of the tool after each call whose outcome is {@link ToolOutcome#OK} */
    public MeteredToolExecutor(String toolName, ToolExecutor delegate, AgentMeters meters,
            SecretRedactor redactor, Consumer<String> onSuccess) {
        this.onSuccess = onSuccess;
        this.toolName = toolName;
        this.delegate = delegate;
        this.meters = meters;
        this.redactor = redactor;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        return observed(() -> delegate.execute(request, memoryId), result -> false);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        return observed(() -> delegate.executeWithContext(request, context),
                ToolExecutionResult::isError);
    }

    private <T> T observed(Supplier<T> call, Predicate<T> isError) {
        long startedAt = System.nanoTime();
        Throwable failure = null;
        T result = null;
        MDC.put(TOOL_KEY, toolName);
        ToolCallOutcome scope = ToolCallOutcome.open();
        try {
            result = call.get();
            return result;
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);
            ToolOutcome outcome = outcomeOf(failure, result, isError, scope);
            scope.close();
            ToolCallOutcome.notifyObserver(outcome);
            meters.tool(toolName, elapsed, outcome);
            if (failure == null) {
                Log.infof("Tool call %s outcome=%s duration=%dms", toolName, outcome.tag(), elapsed.toMillis());
            } else {
                logFailure(failure, elapsed);
            }
            MDC.remove(TOOL_KEY);
            if (outcome == ToolOutcome.OK) {
                onSuccess.accept(toolName);
            }
        }
    }

    private static <T> ToolOutcome outcomeOf(Throwable failure, T result, Predicate<T> isError,
            ToolCallOutcome scope) {
        if (failure != null) {
            return ToolOutcome.ERROR;
        }
        if (scope.reported().isPresent()) {
            return scope.reported().get();
        }
        boolean errored = result != null && isError.test(result);
        return errored ? ToolOutcome.ERROR : ToolOutcome.OK;
    }

    private void logFailure(Throwable failure, Duration elapsed) {
        FailureSummary summary = FailureSummary.of(failure, redactor::redact);
        Log.warnf("Tool call %s outcome=error duration=%dms error=%s cause=%s", toolName,
                elapsed.toMillis(), summary.error(), summary.cause());
    }
}
