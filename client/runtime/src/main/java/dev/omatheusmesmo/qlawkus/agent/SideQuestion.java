package dev.omatheusmesmo.qlawkus.agent;

import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.CurrentTime;
import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Answers {@code /btw <question>}, a side question the owner asks while the agent is busy on something
 * else. It goes to the model directly with the persona and the question and nothing else: no tools, no
 * conversation memory read and none written, so the answer never enters the working memory of the turn
 * that is running and the running turn is not changed. A bare {@code /btw} is the live status command and
 * is left to {@code TaskStatusService}.
 */
@ApplicationScoped
public class SideQuestion {

    static final String FAILURE_REPLY =
            "I could not answer that side question right now. Ask it again, or ask it after the current task.";
    static final String INSTRUCTIONS = """

            The owner asked this as a side question while you are busy with another task. Answer it
            briefly and directly in the language of the question. You have no tools here and cannot see or
            change the task that is running; when the question is about that task, say you will cover it
            when it finishes.
            """;

    private static final Pattern COMMAND = Pattern.compile("(?is)^/btw(?:@\\S+)?\\s+(\\S.*)$");

    private final ChatModel model;
    private final Function<String, String> persona;

    @Inject
    public SideQuestion(ChatModel model, SoulEngine soul, CurrentTime time) {
        this(model, conversation -> soul.getSystemMessage(conversation).orElse("") + "\n\n" + time.sentence());
    }

    SideQuestion(ChatModel model, Function<String, String> persona) {
        this.model = model;
        this.persona = persona;
    }

    /** The question after {@code /btw}, or empty when the text is not a side question (a bare {@code /btw} included). */
    public static Optional<String> questionOf(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = COMMAND.matcher(text.strip());
        return matcher.matches() ? Optional.of(matcher.group(1).strip()) : Optional.empty();
    }

    /** Whether {@code text} is a side question this bean answers. */
    public static boolean claims(String text) {
        return questionOf(text).isPresent();
    }

    /** Answers a claimed message. Blocking: call it from a worker thread. Never throws and never echoes an error. */
    public String reply(String conversation, String text) {
        Optional<String> question = questionOf(text);
        if (question.isEmpty()) {
            return FAILURE_REPLY;
        }
        try {
            String answer = model.chat(List.of(SystemMessage.from(persona.apply(conversation) + INSTRUCTIONS),
                    UserMessage.from(question.get()))).aiMessage().text();
            return answer == null || answer.isBlank() ? FAILURE_REPLY : answer;
        } catch (RuntimeException e) {
            Log.warnf("SideQuestion: the model call failed, exception=%s", e.getClass().getSimpleName());
            return FAILURE_REPLY;
        }
    }
}
