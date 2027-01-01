package dev.omatheusmesmo.qlawkus.session;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.agent.TurnId;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.dto.FeedbackView;
import dev.omatheusmesmo.qlawkus.dto.SessionMessage;
import dev.omatheusmesmo.qlawkus.dto.SessionMessagesPage;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes.Author;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;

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
    private final FeedbackStore feedback;
    private final int retentionCap;

    @Inject
    public SessionTranscript(
            WorkingMemoryStore store,
            SecretRedactor redactor,
            FeedbackStore feedback,
            @ConfigProperty(name = "quarkus.langchain4j.compaction.profiles.\"owner\".retention.max-messages", defaultValue = "2000") int retentionCap) {
        this.store = store;
        this.redactor = redactor;
        this.feedback = feedback;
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
        UserMessage asked = null;
        for (ChatMessage message : stored) {
            if (message instanceof UserMessage user) {
                close(visible, asked);
                asked = user;
                String text = userText(user);
                boolean summarized = SUMMARY.matcher(text).find();
                compacted |= summarized;
                String owner = withoutSummary(text);
                if (!owner.isEmpty()) {
                    visible.add(written(owner));
                }
            } else if (message instanceof ToolExecutionResultMessage toolResult) {
                Author.SESSION.extractBlock(toolResult.text())
                        .map(OutsideMarks::withoutHandover)
                        .filter(body -> !body.isBlank())
                        .ifPresent(body -> visible.add(new SessionMessage("session", redactor.redact(body))));
            } else if (saysSomething(message)) {
                visible.add(new SessionMessage("assistant", redactor.redact(((AiMessage) message).text())));
            }
        }
        close(visible, asked);
        int end = before == null ? visible.size() : Math.min(before, visible.size());
        int start = Math.max(0, end - Math.min(size, MAX_LIMIT));
        return new SessionMessagesPage(memoryId, marked(visible.subList(start, end)),
                start > 0 ? start : null, compacted, stored.size() >= retentionCap);
    }

    /** What the owner wrote, without the summary that a compaction puts in front of it. */
    public static String withoutSummary(String text) {
        return SUMMARY.matcher(text).replaceAll("").strip();
    }

    /** What another session wrote is shown as that, and not as words of the owner. */
    private SessionMessage written(String text) {
        boolean ofASession = ProgramMessage.of(text).filter(ProgramMessage.SESSION_MESSAGE::equals).isPresent();
        return new SessionMessage(ofASession ? "session" : "user",
                redactor.redact(ofASession ? SessionMessages.shown(text) : text));
    }

    /** The messages of this turn, or none when the conversation does not hold a reply of it. */
    public List<ChatMessage> answeredTurn(String memoryId, String turnId) {
        List<ChatMessage> turn = new ArrayList<>();
        for (ChatMessage message : store.getMessages(memoryId)) {
            if (message instanceof UserMessage user) {
                if (!turn.isEmpty()) {
                    break;
                }
                if (TurnId.of(user).filter(turnId::equals).isPresent()) {
                    turn.add(user);
                }
            } else if (!turn.isEmpty()) {
                turn.add(message);
            }
        }
        return turn.stream().anyMatch(SessionTranscript::saysSomething) ? turn : List.of();
    }

    /** A turn with tool calls can say something before each of them. What belongs to the turn goes with its last words. */
    private static void close(List<SessionMessage> visible, UserMessage asked) {
        if (asked != null && !visible.isEmpty() && "assistant".equals(visible.getLast().role())) {
            visible.set(visible.size() - 1,
                    visible.getLast().closing(RecalledFacts.of(asked), TurnId.of(asked).orElse(null)));
        }
    }

    /** The history is worth showing also when the marks cannot be read. */
    private List<SessionMessage> marked(List<SessionMessage> page) {
        List<String> turns = page.stream().map(SessionMessage::turnId).filter(Objects::nonNull).toList();
        Map<String, ReplyFeedback> marks;
        try {
            marks = turns.isEmpty() ? Map.of() : feedback.findAll(turns);
        } catch (RuntimeException e) {
            Log.warnf(e, "Could not read the feedback on replies");
            marks = Map.of();
        }
        List<SessionMessage> messages = new ArrayList<>(page);
        Map<String, ReplyFeedback> found = marks;
        messages.replaceAll(message -> message.turnId() == null || !found.containsKey(message.turnId()) ? message
                : message.with(FeedbackView.of(found.get(message.turnId()))));
        return List.copyOf(messages);
    }

    private static boolean saysSomething(ChatMessage message) {
        return message instanceof AiMessage assistant && assistant.text() != null && !assistant.text().isBlank();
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
