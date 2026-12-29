package dev.omatheusmesmo.qlawkus.redaction;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;

/**
 * Puts the real values back into the answer to one request. They live as long as the request does, and a placeholder
 * that was not in this request stays as it is: nobody can obtain a value by writing the placeholder of another
 * conversation.
 */
final class Originals {

    static final Pattern PLACEHOLDER = Pattern.compile("\\[([A-Za-z]\\w*)_[A-Z0-9]{8}]");

    /**
     * What a tool may receive again. A card or a key stays hidden there, so text that steers the model cannot make a
     * tool send it, and so does what the owner chose to hide with a pattern.
     */
    private static final Set<String> IN_ARGUMENTS = Set.of("EMAIL", "PHONE");

    private final Map<String, String> values;
    private final boolean inReplies;

    /** @param values the real value behind each placeholder of the request */
    Originals(Map<String, String> values, boolean inReplies) {
        this.values = values;
        this.inReplies = inReplies;
    }

    ChatResponse restore(ChatResponse response) {
        if (response == null || response.aiMessage() == null) {
            return response;
        }
        AiMessage answer = response.aiMessage();
        String text = inText(answer.text());
        List<ToolExecutionRequest> calls = answer.toolExecutionRequests().stream().map(this::restore).toList();
        if (Objects.equals(text, answer.text()) && calls.equals(answer.toolExecutionRequests())) {
            return response;
        }
        return response.toBuilder()
                .aiMessage(answer.toBuilder().text(text).toolExecutionRequests(calls).build())
                .build();
    }

    ToolExecutionRequest restore(ToolExecutionRequest call) {
        String arguments = replace(call.arguments(), IN_ARGUMENTS::contains);
        return Objects.equals(arguments, call.arguments()) ? call : call.toBuilder().arguments(arguments).build();
    }

    String inText(String text) {
        return inReplies ? replace(text, name -> true) : text;
    }

    private String replace(String text, Predicate<String> restored) {
        if (text == null || text.indexOf('[') < 0) {
            return text;
        }
        Matcher placeholder = PLACEHOLDER.matcher(text);
        StringBuilder out = null;
        while (placeholder.find()) {
            String value = restored.test(placeholder.group(1)) ? values.get(placeholder.group()) : null;
            if (value != null) {
                out = out == null ? new StringBuilder() : out;
                placeholder.appendReplacement(out, Matcher.quoteReplacement(value));
            }
        }
        return out == null ? text : placeholder.appendTail(out).toString();
    }
}
