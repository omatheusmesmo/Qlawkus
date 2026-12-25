package dev.omatheusmesmo.qlawkus.tool;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TurnContextChatMemory;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import io.quarkus.arc.ClientProxy;

/**
 * Which {@link Toolkit toolkits} a request offers. Nothing is stored: a kit is open while the answer of
 * {@code openToolkit} is among the messages sent to the model, so it stays open for the conversation, across a
 * restart too, and closes when that answer is compacted away.
 */
@ApplicationScoped
public class Toolkits {

    private final AgentConfig config;
    private final AgentDeliveryContext delivery;
    private final Instance<Object> tools;

    @Inject
    Toolkits(AgentConfig config, AgentDeliveryContext delivery, @QlawTool Instance<Object> tools) {
        this.config = config;
        this.delivery = delivery;
        this.tools = tools;
    }

    /** With tool search on there are no kits: the search finds the tools itself, and only in the full catalog. */
    public boolean enabled() {
        return config.toolkits().enabled() && !config.toolSearch().enabled();
    }

    /**
     * Whether the turn that starts on this thread asks for its tools again on every round. A crew worker does not:
     * its grant is read from the thread that starts the turn, and a later round may run on another one.
     */
    boolean applyToThisTurn() {
        return enabled() && !ConversationId.isCrew(delivery.memoryId());
    }

    /** A crew worker gets exactly the tools of its grant, and a listing with no request gets all of them. */
    boolean applyTo(ToolProviderRequest request) {
        return enabled() && request != null
                && !(request.chatMemoryId() instanceof String conversation && ConversationId.isCrew(conversation));
    }

    /** The names of the toolkits the extensions of this distribution declare. */
    SortedSet<String> names() {
        SortedSet<String> names = new TreeSet<>();
        for (Object tool : tools) {
            Toolkit kit = QlawToolProvider.resolveBeanClass(ClientProxy.unwrap(tool)).getAnnotation(Toolkit.class);
            if (kit != null) {
                names.add(kit.name());
            }
        }
        return names;
    }

    /** The toolkits opened in {@code messages}, in the order they were opened. */
    static Set<String> openIn(List<ChatMessage> messages) {
        if (messages == null) {
            return Set.of();
        }
        return TurnContextChatMemory.withoutContext(messages).stream()
                .filter(ToolExecutionResultMessage.class::isInstance)
                .map(ToolExecutionResultMessage.class::cast)
                .filter(result -> OpenToolkitTool.NAME.equals(result.toolName()))
                .map(ToolExecutionResultMessage::text)
                .filter(text -> text != null && text.startsWith(OpenToolkitTool.OPENED))
                .map(text -> text.substring(OpenToolkitTool.OPENED.length()).strip())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    static String describe(SortedMap<String, SortedSet<String>> kits) {
        return kits.entrySet().stream()
                .map(kit -> kit.getKey() + " (" + String.join(", ", kit.getValue()) + ")")
                .collect(Collectors.joining("; "));
    }
}
