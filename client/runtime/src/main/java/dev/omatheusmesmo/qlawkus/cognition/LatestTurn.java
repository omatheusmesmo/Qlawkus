package dev.omatheusmesmo.qlawkus.cognition;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;

/**
 * The turn that just ended, cut from the conversation {@link ChatCompletedEvent} carries. The event holds the whole
 * window, which can be thousands of messages, and it is fired once per turn: work that reads all of it pays for the
 * same old turns again after every message, and finds in them again what it already kept.
 */
public final class LatestTurn {

    static final int MAX_CHARS = 16_000;
    static final int MAX_MESSAGE_CHARS = 1_000;

    private LatestTurn() {
    }

    /** The newest user message and everything after it, empty when nobody asked anything. */
    public static List<ChatMessage> messages(Iterable<ChatMessage> conversation) {
        List<ChatMessage> turn = new ArrayList<>();
        for (ChatMessage message : conversation) {
            if (message instanceof UserMessage) {
                turn.clear();
                turn.add(message);
            } else if (!turn.isEmpty()) {
                turn.add(message);
            }
        }
        return turn;
    }

    /** Which program wrote the message that started the newest turn, empty when the owner did. */
    static Optional<ProgramMessage> startedByProgram(Iterable<ChatMessage> conversation) {
        return messages(conversation).stream().findFirst()
                .map(asked -> ConversationFormatter.format(List.of(asked)))
                .flatMap(ProgramMessage::of);
    }

    /** The newest user message and the final answer that followed it, without the tools in between. */
    public static List<ChatMessage> exchange(Iterable<ChatMessage> conversation) {
        List<ChatMessage> turn = messages(conversation);
        if (turn.isEmpty()) {
            return List.of();
        }
        ChatMessage answer = null;
        for (ChatMessage message : turn) {
            if (message instanceof AiMessage ai && !ai.hasToolExecutionRequests()) {
                answer = message;
            }
        }
        return answer == null ? List.of(turn.getFirst()) : List.of(turn.getFirst(), answer);
    }

    /**
     * {@code turn} as text, with the tool calls, each message cut to its beginning. Past {@link #MAX_CHARS} the oldest
     * tool rounds go first, so what the owner asked for and how it ended are always there.
     */
    static String transcript(List<ChatMessage> turn) {
        if (turn.isEmpty()) {
            return "";
        }
        String request = line(turn.getFirst());
        int left = MAX_CHARS - request.length();
        Deque<String> lines = new ArrayDeque<>();
        for (int i = turn.size() - 1; i > 0; i--) {
            String line = line(turn.get(i));
            left -= line.length();
            if (left < 0) {
                break;
            }
            lines.addFirst(line);
        }
        return request + String.join("", lines);
    }

    private static String line(ChatMessage message) {
        StringBuilder text = new StringBuilder(ConversationFormatter.format(List.of(message)).stripTrailing());
        if (message instanceof AiMessage ai && ai.hasToolExecutionRequests()) {
            for (ToolExecutionRequest call : ai.toolExecutionRequests()) {
                text.append(" [calls ").append(call.name()).append(' ').append(call.arguments()).append(']');
            }
        }
        return (text.length() > MAX_MESSAGE_CHARS ? text.substring(0, MAX_MESSAGE_CHARS) + " [cut]" : text) + "\n";
    }
}
