package dev.omatheusmesmo.qlawkus.approval;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolGroups;

/**
 * Holds a call that would reach a web address the model put together after it was shown content from outside. A page, an
 * email or a remote tool can ask the model to read something private and open an address that carries it, and opening
 * a page is a read, so the permission matrix lets it through. The guard does not judge the request, only where the
 * address came from: one copied from the owner, from a page or from a search result carries nothing the other side does
 * not already have.
 *
 * <p>
 * A command is stricter. The shell expands what it is given, so an address a page supplied can still pick up private
 * data on the way, and only one the owner wrote is let through. An address is not known for being in the model's own
 * words, anywhere the model could have written it first (a file, a spreadsheet, an event, a draft, a worker's report),
 * in the result of a call that already carried it, or in the message that reports the owner's decision, which quotes
 * the held call.
 *
 * <p>
 * Work handed to another turn is checked when it is handed over, because the text the model wrote arrives there as a
 * user message.
 *
 * <p>
 * The evidence is the context of the last request of the conversation, as its memory built it. A conversation the
 * guard was never shown is held.
 */
@ApplicationScoped
public class UnseenAddressGuard {

    /** The tool that opens a page. */
    public static final String FETCH = "fetchUrl";
    /** The tools whose text becomes the request of another turn, where it would read as the owner's words. */
    public static final Set<String> HANDOVERS = Set.of("runSpecialists", "startCrew", "runCrewTemplate", "retryWorker",
            "scheduleTask", "configureHeartbeat", "createSpecialist");

    private static final int MAX_CONVERSATIONS = 32;
    private static final Set<String> PAGES = Set.of("webfetch", "websearch");
    private static final Set<String> OUTSIDE = Set.of("webfetch", "websearch", "gmail", "calendar", "drive", "sheets",
            "storage", "skillhub", "specialists", ToolGroups.EXTERNAL);
    private static final Pattern ADDRESS = Pattern.compile("https?://[^\\s\"'<>|;`\\\\]+", Pattern.CASE_INSENSITIVE);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final boolean enabled;
    private final ToolAccessRegistry access;
    private final Map<String, List<ChatMessage>> contexts = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<ChatMessage>> eldest) {
                    return size() > MAX_CONVERSATIONS;
                }
            });

    @Inject
    public UnseenAddressGuard(ApprovalConfig config, ToolAccessRegistry access) {
        this(config.holdUnseenAddresses(), access);
    }

    UnseenAddressGuard(boolean enabled, ToolAccessRegistry access) {
        this.enabled = enabled;
        this.access = access;
    }

    /** Records the messages about to be sent to the model in this conversation. */
    public void shown(Object memoryId, List<ChatMessage> context) {
        if (enabled) {
            contexts.put(String.valueOf(memoryId), List.copyOf(context));
        }
    }

    /** Whether this call has to wait for the owner because of an address in its arguments. */
    public boolean holds(String toolName, String arguments, Object memoryId) {
        boolean linksCount = FETCH.equals(toolName) || HANDOVERS.contains(toolName);
        if (!enabled || !linksCount && access.classOf(toolName) != AccessClass.EXECUTE) {
            return false;
        }
        List<String> addresses = addressesIn(arguments);
        if (addresses.isEmpty()) {
            return false;
        }
        List<ChatMessage> context = contexts.get(String.valueOf(memoryId));
        if (context == null) {
            return true;
        }
        return context.stream().anyMatch(this::isOutside)
                && !addresses.stream().allMatch(address -> isKnown(address, context, linksCount));
    }

    private boolean isKnown(String address, List<ChatMessage> context, boolean linksCount) {
        Map<String, String> callArguments = new HashMap<>();
        for (ChatMessage message : context) {
            if (message instanceof AiMessage ai) {
                for (ToolExecutionRequest call : ai.toolExecutionRequests()) {
                    callArguments.put(String.valueOf(call.id()), String.join("\n", addressesIn(call.arguments())));
                }
            } else if (message instanceof UserMessage user) {
                String text = textOf(user);
                if (!text.startsWith(ApprovalResumePrompt.HEADER) && mentions(text, address)) {
                    return true;
                }
            } else if (linksCount && message instanceof ToolExecutionResultMessage result && PAGES.contains(groupOf(result))
                    && !mentions(callArguments.getOrDefault(String.valueOf(result.id()), ""), address)
                    && mentions(result.text(), address)) {
                return true;
            }
        }
        return false;
    }

    private boolean isOutside(ChatMessage message) {
        return message instanceof ToolExecutionResultMessage result && OUTSIDE.contains(groupOf(result));
    }

    private String groupOf(ToolExecutionResultMessage result) {
        return access.entry(result.toolName()).map(ToolGroups::of).orElse(ToolGroups.EXTERNAL);
    }

    private static String textOf(UserMessage message) {
        StringBuilder text = new StringBuilder();
        for (Content content : message.contents()) {
            if (content instanceof TextContent part) {
                text.append(part.text()).append('\n');
            }
        }
        return text.toString();
    }

    /** Whether the text holds the address as a whole, or as the start of a longer one, with or without its scheme. */
    private static boolean mentions(String text, String address) {
        if (text == null) {
            return false;
        }
        int end = address.length();
        while (address.charAt(end - 1) == '/') {
            end--;
        }
        String bare = address.substring(Math.min(address.indexOf("://") + 3, end), end);
        if (bare.isEmpty()) {
            return false;
        }
        for (int at = text.indexOf(bare); at >= 0; at = text.indexOf(bare, at + 1)) {
            if (!continuesBefore(text, at) && !continuesAfter(text, at + bare.length())) {
                return true;
            }
        }
        return false;
    }

    private static boolean continuesBefore(String text, int start) {
        return start > 0 && (isNameChar(text.charAt(start - 1)) || text.charAt(start - 1) == '.');
    }

    private static boolean continuesAfter(String text, int end) {
        return end < text.length() && (isNameChar(text.charAt(end))
                || text.charAt(end) == '.' && end + 1 < text.length() && isNameChar(text.charAt(end + 1)));
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '-' || c == '_';
    }

    private static List<String> addressesIn(String arguments) {
        List<String> found = new ArrayList<>();
        if (arguments == null || arguments.isBlank()) {
            return found;
        }
        try {
            collect(JSON.readTree(arguments), found);
        } catch (JsonProcessingException notJson) {
            collect(arguments, found);
        }
        return found;
    }

    private static void collect(JsonNode node, List<String> found) {
        if (node.isValueNode()) {
            collect(node.asText(), found);
        }
        node.forEach(child -> collect(child, found));
    }

    private static void collect(String text, List<String> found) {
        Matcher address = ADDRESS.matcher(text);
        while (address.find()) {
            found.add(address.group());
        }
    }
}
