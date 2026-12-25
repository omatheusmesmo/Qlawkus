package dev.omatheusmesmo.qlawkus.agent;

import java.util.function.Function;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.quarkus.logging.Log;

/**
 * What a turn answers when the model asks for a tool that does not exist. The framework looks the name up and
 * calls this only on a miss; the default raised, which ended a turn of several minutes on one wrong name. The
 * answer is an error result for that call, so the model reads it, picks a real tool or answers without one, and
 * the miss still counts as a tool round toward the ceiling, so a model that only invents names still stops.
 *
 * <p>
 * The name is model output: it is cut to a bounded length and anything outside letters, digits and
 * {@code _ . : -} becomes {@code ?}, in the text, the log and the result. The model's arguments are never
 * repeated.
 *
 * <p>
 * Only the {@code AgentService} path uses it. A declarative {@code QlawkusAgent}, which every messaging channel
 * and every crew worker goes through, has no way to set this strategy until
 * <a href="https://github.com/quarkiverse/quarkus-langchain4j/issues/3358">quarkiverse/quarkus-langchain4j#3358</a>
 * is fixed; this bean is the one to supply then.
 */
@ApplicationScoped
public class UnknownToolResult implements Function<ToolExecutionRequest, ToolExecutionResultMessage> {

    static final int MAX_NAME_LENGTH = 64;

    private final AgentMeters meters;

    @Inject
    public UnknownToolResult(AgentMeters meters) {
        this.meters = meters;
    }

    @Override
    public ToolExecutionResultMessage apply(ToolExecutionRequest request) {
        String name = safe(request.name());
        Log.warnf("model asked for an unknown tool name=%s", name);
        meters.unknownTool();
        String text = "Error: there is no tool named \"" + name + "\". Available tools are chosen by the system; "
                + "use one of the tools you were given, or answer without a tool.";
        return ToolExecutionResultMessage.builder().id(request.id()).toolName(name).text(text).build();
    }

    private static String safe(String name) {
        if (name == null) {
            return "";
        }
        String bounded = name.length() > MAX_NAME_LENGTH ? name.substring(0, MAX_NAME_LENGTH) : name;
        return bounded.replaceAll("[^A-Za-z0-9_.:-]", "?");
    }
}
