package dev.omatheusmesmo.qlawkus.session;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.dto.SessionMessage;
import dev.omatheusmesmo.qlawkus.dto.SessionMessagesPage;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * What a session's owner and assistant said, read from working memory for the sessions API and the console.
 *
 * <p>
 * Only user and assistant text is returned: system messages, tool calls and tool results are left out. The
 * compaction pipeline stores its summary as a user message ({@code <conversation_summary>} block, sometimes folded
 * in front of the owner's real text), so the block is cut and a message with nothing left is skipped; the page then
 * says {@code compacted}. Text is redacted on read. A cursor is an index into this visible list, which only grows
 * at its end, so it stays valid while new turns arrive (compaction or the retention cap moving the start shifts it).
 */
@ApplicationScoped
public class SessionTranscript {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    private static final Pattern SUMMARY = Pattern.compile("<conversation_summary>.*?</conversation_summary>\\s*",
            Pattern.DOTALL);

    private final WorkingMemoryStore store;
    private final SecretRedactor redactor;
    private final int retentionCap;

    @Inject
    public SessionTranscript(
            WorkingMemoryStore store,
            SecretRedactor redactor,
            @ConfigProperty(name = "quarkus.langchain4j.compaction.profiles.\"owner\".retention.max-messages", defaultValue = "2000") int retentionCap) {
        this.store = store;
        this.redactor = redactor;
        this.retentionCap = retentionCap;
    }

    public SessionMessagesPage page(String memoryId, Integer before, Integer limit) {
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1) {
            throw new IllegalArgumentException("limit must be at least 1.");
        }
        if (before != null && before < 0) {
            throw new IllegalArgumentException("before must not be negative.");
        }
        List<ChatMessage> stored = store.getMessages(memoryId);
        List<SessionMessage> visible = new ArrayList<>();
        boolean compacted = false;
        List<String> recalled = List.of();
        for (ChatMessage message : stored) {
            if (message instanceof UserMessage user) {
                giveToLastReply(visible, recalled);
                recalled = RecalledFacts.of(user);
                String text = userText(user);
                boolean summarized = SUMMARY.matcher(text).find();
                compacted |= summarized;
                String owner = SUMMARY.matcher(text).replaceAll("").strip();
                if (!owner.isEmpty()) {
                    visible.add(new SessionMessage("user", redactor.redact(owner)));
                }
            } else if (message instanceof AiMessage assistant && assistant.text() != null
                    && !assistant.text().isBlank()) {
                visible.add(new SessionMessage("assistant", redactor.redact(assistant.text())));
            }
        }
        giveToLastReply(visible, recalled);
        int end = before == null ? visible.size() : Math.min(before, visible.size());
        int start = Math.max(0, end - Math.min(size, MAX_LIMIT));
        return new SessionMessagesPage(memoryId, List.copyOf(visible.subList(start, end)),
                start > 0 ? start : null, compacted, stored.size() >= retentionCap);
    }

    /** A turn with tool calls can say something before each of them. The facts go with its last words. */
    private static void giveToLastReply(List<SessionMessage> visible, List<String> recalled) {
        if (!recalled.isEmpty() && !visible.isEmpty() && "assistant".equals(visible.getLast().role())) {
            visible.set(visible.size() - 1, new SessionMessage("assistant", visible.getLast().text(), recalled));
        }
    }

    private static String userText(UserMessage user) {
        if (user.hasSingleText()) {
            return user.singleText();
        }
        StringBuilder text = new StringBuilder();
        for (Content content : user.contents()) {
            if (content instanceof TextContent part) {
                if (!text.isEmpty()) {
                    text.append('\n');
                }
                text.append(part.text());
            }
        }
        return text.toString();
    }
}
