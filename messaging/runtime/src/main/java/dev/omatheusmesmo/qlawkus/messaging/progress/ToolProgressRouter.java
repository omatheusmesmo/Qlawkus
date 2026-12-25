package dev.omatheusmesmo.qlawkus.messaging.progress;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.observability.api.event.AiServiceResponseReceivedEvent;
import dev.langchain4j.observability.api.event.ToolExecutedEvent;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.QlawkusAgent;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkiverse.langchain4j.observability.AiServiceSelector;

/**
 * Routes the AI service's tool events to the messaging turn that owns the memory id. A turn is
 * registered right before the agent call and removed right after it, so the events of REST, console
 * and background work, which have no registered turn, are ignored. The events fire on the thread
 * that runs the agent call, which is the thread the tool sees its delivery context on. Each turn also counts what
 * the model asked its tools to do, classified by the same lookup the approval gate uses (a tool nobody classified is
 * {@link AccessClass#EXECUTE}), so a failed turn can be told apart from one that could not have changed anything.
 */
@ApplicationScoped
public class ToolProgressRouter {

    @Inject
    SecretRedactor redactor;

    @Inject
    PermissionPolicy permissions;

    private final Map<String, ToolProgressTurn> turns = new ConcurrentHashMap<>();
    private final Function<String, AccessClass> classifier;

    public ToolProgressRouter() {
        this.classifier = this::accessClassOf;
    }

    /** A router that classifies tools with {@code classifier}, for tests that have no permission policy. */
    public ToolProgressRouter(Function<String, AccessClass> classifier) {
        this.classifier = classifier;
    }

    private AccessClass accessClassOf(String toolName) {
        return permissions == null ? AccessClass.EXECUTE : permissions.matrix().resolve(toolName).accessClass();
    }

    /** Records that the model asked for a tool in the turn of {@code memoryId}, when a turn is open for it. */
    public void toolRequested(String memoryId, String id, String name, String arguments) {
        ToolProgressTurn turn = turns.get(memoryId);
        if (turn != null) {
            turn.toolRequested(id, name, arguments);
        }
    }

    public ToolProgressTurn begin(String memoryId, ToolProgressReporter reporter) {
        ToolProgressTurn turn = new ToolProgressTurn(reporter, classifier);
        turns.put(memoryId, turn);
        return turn;
    }

    public void end(String memoryId, ToolProgressTurn turn) {
        turns.remove(memoryId, turn);
    }

    public void compactionInProgress(String memoryId) {
        ToolProgressTurn turn = turns.get(memoryId);
        if (turn != null) {
            turn.compactionInProgress();
        }
    }

    void onAgentModelResponse(@Observes @AiServiceSelector(AgentService.class) AiServiceResponseReceivedEvent event) {
        modelResponded(event);
    }

    void onRunnerModelResponse(@Observes @AiServiceSelector(QlawkusAgent.class) AiServiceResponseReceivedEvent event) {
        modelResponded(event);
    }

    void onAgentToolExecuted(@Observes @AiServiceSelector(AgentService.class) ToolExecutedEvent event) {
        toolExecuted(event);
    }

    void onRunnerToolExecuted(@Observes @AiServiceSelector(QlawkusAgent.class) ToolExecutedEvent event) {
        toolExecuted(event);
    }

    private void modelResponded(AiServiceResponseReceivedEvent event) {
        ToolProgressTurn turn = turnFor(event.invocationContext());
        if (turn == null || event.response() == null || event.response().aiMessage() == null) {
            return;
        }
        List<ToolExecutionRequest> requests = event.response().aiMessage().toolExecutionRequests();
        if (requests == null) {
            return;
        }
        for (ToolExecutionRequest request : requests) {
            turn.toolRequested(request.id(), request.name(), redactedArguments(request));
        }
    }

    private void toolExecuted(ToolExecutedEvent event) {
        ToolProgressTurn turn = turnFor(event.invocationContext());
        if (turn != null) {
            turn.toolExecuted(event.request().id(), event.request().name());
        }
    }

    private ToolProgressTurn turnFor(InvocationContext context) {
        if (context == null || context.chatMemoryId() == null) {
            return null;
        }
        return turns.get(String.valueOf(context.chatMemoryId()));
    }

    private String redactedArguments(ToolExecutionRequest request) {
        return request.arguments() == null ? null : redactor.redact(request.arguments());
    }
}
