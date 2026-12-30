package dev.omatheusmesmo.qlawkus.approval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Holds a call that would reach a web address the model put together after it was shown content from outside. A page, an
 * email or a remote tool can ask the model to read something private and open an address that carries it, and opening
 * a page is a read, so the permission matrix lets it through. The guard does not judge the request, only where the
 * address came from: one copied from the owner, from a page or from a search result carries nothing the other side does
 * not already have.
 *
 * <p>
 * A command is stricter. The shell expands what it is given, so an address a page supplied can still pick up private
 * data on the way, and only one the owner wrote is let through. What someone else wrote in the chat counts like a page,
 * and a recalled fact does not count, because the model wrote it. An address is not known for being in the model's own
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

    /** The kind of the block that holds a chat message of someone other than the owner. */
    public static final String CHAT_MESSAGE = "message";

    /** The tools that download from an address, where a built one could carry something to its owner. */
    private static final Set<String> DOWNLOADS = Set.of(FETCH, "previewSkill", "listSkillsInSource", "installSkill",
            "installSkillsFromSource");

    private static final Set<String> PAGES = Set.of("webfetch", "websearch", "skillhub");
    private static final Pattern ADDRESS = Pattern.compile("https?://[^\\s\"'<>|;`\\\\]+", Pattern.CASE_INSENSITIVE);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final boolean enabled;
    private final ToolAccessRegistry access;
    private final OutsideContent outside;

    @Inject
    public UnseenAddressGuard(ApprovalConfig config, ToolAccessRegistry access, OutsideContent outside) {
        this(config.holdUnseenAddresses(), access, outside);
    }

    UnseenAddressGuard(boolean enabled, ToolAccessRegistry access, OutsideContent outside) {
        this.enabled = enabled;
        this.access = access;
        this.outside = outside;
    }

    /** Whether this call has to wait for the owner because of an address in its arguments. */
    public boolean holds(String toolName, String arguments, Object memoryId) {
        boolean linksCount = DOWNLOADS.contains(toolName) || HANDOVERS.contains(toolName);
        if (!enabled || !linksCount && access.classOf(toolName) != AccessClass.EXECUTE) {
            return false;
        }
        List<String> addresses = addressesIn(arguments);
        if (addresses.isEmpty()) {
            return false;
        }
        List<ChatMessage> context = outside.contextOf(memoryId).orElse(null);
        if (context == null) {
            return true;
        }
        return context.stream().anyMatch(this::fromOutside)
                && !addresses.stream().allMatch(address -> isKnown(address, context, linksCount));
    }

    private boolean fromOutside(ChatMessage message) {
        return outside.isOutside(message) || outside.broughtBy(message).isPresent();
    }

    private boolean isKnown(String address, List<ChatMessage> context, boolean linksCount) {
        Map<String, String> callArguments = new HashMap<>();
        for (ChatMessage message : context) {
            if (message instanceof AiMessage ai) {
                for (ToolExecutionRequest call : ai.toolExecutionRequests()) {
                    callArguments.put(String.valueOf(call.id()), String.join("\n", addressesIn(call.arguments())));
                }
            } else if (message instanceof UserMessage user) {
                String text = OutsideContent.textOf(user);
                String counted = linksCount
                        ? UntrustedFrame.withoutBlocks(text) + "\n" + UntrustedFrame.blocksOf(CHAT_MESSAGE, text)
                        : UntrustedFrame.withoutBlocks(text);
                if (!text.startsWith(ApprovalResumePrompt.HEADER) && mentions(counted, address)) {
                    return true;
                }
            } else if (linksCount && message instanceof ToolExecutionResultMessage result
                    && PAGES.contains(outside.groupOf(result))
                    && !mentions(callArguments.getOrDefault(String.valueOf(result.id()), ""), address)
                    && mentions(result.text(), address)) {
                return true;
            }
        }
        return false;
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
        } catch (JacksonException notJson) {
            collect(arguments, found);
        }
        return found;
    }

    private static void collect(JsonNode node, List<String> found) {
        if (node.isValueNode()) {
            collect(node.asString(""), found);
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
