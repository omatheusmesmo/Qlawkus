package dev.omatheusmesmo.qlawkus.model;

import java.util.ArrayList;
import java.util.List;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuard;

/**
 * Measures a chat request against a model's context window and makes it fit. The count is an estimate, not
 * the provider's tokenizer: three characters per token, which overcounts English prose and is close for
 * JSON and code, plus a few tokens per message, so a request it passes leaves room rather than none.
 *
 * <p>
 * Only tool results are cut, the longest first, keeping the start and the end of each with a marker that
 * tells the model text was removed. The instructions, the owner's words, the model's own messages and the
 * tool definitions are never touched: a request whose fixed part does not fit is refused.
 */
public final class ContextBudget {

    private static final int CHARS_PER_TOKEN = 3;
    private static final int TOKENS_PER_MESSAGE = 4;
    private static final int MIN_RESERVE = 512;
    private static final int MIN_KEPT_CHARS = 600;

    private ContextBudget() {
    }

    /** The estimated number of tokens the request takes, tool definitions included. */
    public static int estimate(ChatRequest request) {
        long chars = 0;
        int messages = 0;
        for (ChatMessage message : request.messages()) {
            chars += chars(message);
            messages++;
        }
        List<ToolSpecification> tools = request.toolSpecifications();
        if (tools != null) {
            for (ToolSpecification tool : tools) {
                chars += length(tool.name()) + length(tool.description())
                        + (tool.parameters() == null ? 0 : tool.parameters().toString().length());
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, ceil(chars) + (long) messages * TOKENS_PER_MESSAGE);
    }

    /**
     * The tokens of {@code window} the request may take: the rest is kept for the answer, the requested maximum
     * output when the request names one (at most half the window), otherwise an eighth of it.
     */
    public static int usable(ChatRequest request, int window) {
        Integer maxOutput = request.maxOutputTokens();
        int reserve = maxOutput != null && maxOutput > 0
                ? Math.min(maxOutput, window / 2)
                : Math.max(MIN_RESERVE, window / 8);
        return Math.max(0, window - reserve);
    }

    /**
     * The request unchanged when it fits {@code window}, otherwise a copy whose longest tool results are cut
     * until it does. A repeated read that points to a result cut here no longer has its text in the request, so
     * the {@link RereadGuard} replaces it.
     *
     * @throws ContextOverflowException when it cannot fit even with every tool result cut to its minimum
     */
    public static ChatRequest fit(ChatRequest request, String tier, int window) {
        int usable = usable(request, window);
        int needed = estimate(request);
        if (needed <= usable) {
            return request;
        }
        List<ChatMessage> original = request.messages();
        List<ChatMessage> messages = new ArrayList<>(original);
        int[] kept = new int[original.size()];
        for (int i = 0; i < kept.length; i++) {
            kept[i] = original.get(i) instanceof ToolExecutionResultMessage result ? length(result.text()) : 0;
        }
        while (estimate(request.toBuilder().messages(messages).build()) > usable) {
            int longest = longestCuttable(kept);
            if (longest < 0) {
                throw new ContextOverflowException(tier, needed, window);
            }
            kept[longest] = Math.max(MIN_KEPT_CHARS, kept[longest] / 2);
            messages.set(longest, cut((ToolExecutionResultMessage) original.get(longest), kept[longest]));
        }
        return request.toBuilder().messages(RereadGuard.withoutDanglingPointers(messages)).build();
    }

    private static int longestCuttable(int[] kept) {
        int found = -1;
        int longest = MIN_KEPT_CHARS;
        for (int i = 0; i < kept.length; i++) {
            if (kept[i] > longest) {
                longest = kept[i];
                found = i;
            }
        }
        return found;
    }

    private static ToolExecutionResultMessage cut(ToolExecutionResultMessage result, int keep) {
        String text = result.text();
        int head = keep * 2 / 3;
        int tail = keep - head;
        String shortened = text.substring(0, head)
                + "\n[... " + (text.length() - keep) + " characters cut to fit the model's context window; "
                + "ask for a narrower part if you need them ...]\n"
                + text.substring(text.length() - tail);
        return ToolExecutionResultMessage.builder().id(result.id()).toolName(result.toolName()).text(shortened)
                .isError(result.isError()).attributes(result.attributes()).build();
    }

    private static long chars(ChatMessage message) {
        return switch (message) {
            case SystemMessage system -> length(system.text());
            case UserMessage user -> user.contents().stream()
                    .mapToLong(content -> content instanceof TextContent text ? length(text.text()) : 0)
                    .sum();
            case AiMessage ai -> length(ai.text()) + (ai.toolExecutionRequests() == null ? 0
                    : ai.toolExecutionRequests().stream().mapToLong(ContextBudget::chars).sum());
            case ToolExecutionResultMessage result -> length(result.text()) + length(result.toolName());
            default -> 0;
        };
    }

    private static long chars(ToolExecutionRequest request) {
        return length(request.name()) + length(request.arguments());
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }

    private static long ceil(long chars) {
        return (chars + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
    }
}
