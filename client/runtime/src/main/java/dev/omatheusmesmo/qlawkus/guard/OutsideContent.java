package dev.omatheusmesmo.qlawkus.guard;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolGroups;
import io.quarkiverse.langchain4j.compaction.CompactionMessages;

/**
 * What the model was last shown in each conversation, and which of it someone other than the owner wrote. The guards of
 * the tool calls read their evidence here, from the context of the last request as the memory of the conversation built
 * it.
 */
@ApplicationScoped
public class OutsideContent {

    private static final int MAX_CONVERSATIONS = 32;
    private static final Set<String> GROUPS = Set.of("webfetch", "websearch", "gmail", "calendar", "drive", "sheets",
            "storage", "skillhub", "specialists", ToolGroups.EXTERNAL);

    /** Tools of those groups that return only what the owner or the agent wrote here. */
    public static final Set<String> OWN_WORDS = Set.of("askOwner", "listSpecialists", "listCrewTemplates",
            "viewCrewTemplate", "proposeCrewTemplate");

    /**
     * Where the outside content of a turn came from.
     *
     * @param tool the tool that read it, or empty when it came in a message
     */
    public record Source(Optional<String> tool) {
    }

    private final ToolAccessRegistry access;
    private final Map<String, List<ChatMessage>> contexts = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<ChatMessage>> eldest) {
                    return size() > MAX_CONVERSATIONS;
                }
            });

    @Inject
    public OutsideContent(ToolAccessRegistry access) {
        this.access = access;
    }

    /** Records the messages about to be sent to the model in this conversation. */
    public void shown(Object memoryId, List<ChatMessage> context) {
        contexts.put(String.valueOf(memoryId), List.copyOf(context));
    }

    /** The messages last sent to the model in this conversation, or empty for one nothing was recorded for. */
    public Optional<List<ChatMessage>> contextOf(Object memoryId) {
        return Optional.ofNullable(contexts.get(String.valueOf(memoryId)));
    }

    /** The permission group of the tool that gave this result. */
    public String groupOf(ToolExecutionResultMessage result) {
        return access.entry(result.toolName()).map(ToolGroups::of).orElse(ToolGroups.EXTERNAL);
    }

    /** Whether the message is the result of a tool that deals with things from outside. */
    public boolean isOutside(ChatMessage message) {
        return message instanceof ToolExecutionResultMessage result && GROUPS.contains(groupOf(result));
    }

    /** Whether what this tool returns was written by someone else. A tool that changes something only confirms it. */
    public static boolean returnsOutsideContent(ToolAccessEntry entry) {
        return entry.accessClass() == AccessClass.READ && !OWN_WORDS.contains(entry.tool())
                && GROUPS.contains(ToolGroups.of(entry));
    }

    /**
     * The last outside content the model was shown since the owner last wrote, or empty. A message the program wrote,
     * such as the one that reports a decision, goes on with what came before it. A conversation nothing was recorded for
     * counts as one that was shown some.
     */
    public Optional<Source> sinceTheOwnerWrote(Object memoryId) {
        Optional<List<ChatMessage>> context = contextOf(memoryId);
        if (context.isEmpty()) {
            return Optional.of(new Source(Optional.empty()));
        }
        for (ChatMessage message : context.get().reversed()) {
            if (message instanceof ToolExecutionResultMessage result
                    && access.entry(result.toolName()).map(OutsideContent::returnsOutsideContent).orElse(true)) {
                return Optional.of(new Source(Optional.of(result.toolName())));
            }
            if (message instanceof UserMessage user) {
                String text = textOf(user);
                if (UntrustedFrame.isIn(text)) {
                    return Optional.of(new Source(Optional.empty()));
                }
                if (ProgramMessage.of(text).isEmpty() && !CompactionMessages.isDerived(user)) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /** The text of a message, one part on each line. */
    public static String textOf(UserMessage message) {
        StringBuilder text = new StringBuilder();
        message.contents().forEach(content -> {
            if (content instanceof TextContent part) {
                text.append(part.text()).append('\n');
            }
        });
        return text.toString();
    }
}
