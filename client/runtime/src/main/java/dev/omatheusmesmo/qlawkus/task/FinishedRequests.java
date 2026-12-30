package dev.omatheusmesmo.qlawkus.task;

import java.util.List;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;

/**
 * Finds the newest request of the owner that got a final answer, which is what {@code repeat} copies.
 *
 * <p>
 * A request still waiting for its answer, such as the one that asks to repeat, is not finished. A turn that a scheduled
 * task or a routine started is never a request of the owner. The turn after an approval is part of the request before it.
 */
final class FinishedRequests {

    private FinishedRequests() {
    }

    /**
     * @throws IllegalArgumentException when there is none, or when the newest one cannot be copied. An older one is not
     *         taken in its place, because the owner did not mean that one.
     */
    static String latest(List<ChatMessage> conversation) {
        UserMessage asked = null;
        UserMessage finished = null;
        for (ChatMessage message : RecalledMemory.withoutRecall(conversation)) {
            if (message instanceof UserMessage user) {
                asked = next(user, asked);
            } else if (asked != null && message instanceof AiMessage ai && !ai.hasToolExecutionRequests()) {
                finished = asked;
                asked = null;
            }
        }
        if (finished == null) {
            throw new IllegalArgumentException("this conversation has no finished request to repeat; ask the owner what "
                    + "to schedule");
        }
        if (!finished.hasSingleText() || finished.singleText().isBlank()) {
            throw new IllegalArgumentException("the last finished request is not only text, so it cannot be copied; ask "
                    + "the owner what to schedule and pass it as task");
        }
        return finished.singleText().strip();
    }

    private static UserMessage next(UserMessage user, UserMessage asked) {
        if (!user.hasSingleText()) {
            return user;
        }
        var program = ProgramMessage.of(user.singleText());
        if (program.isEmpty()) {
            return user;
        }
        return program.get().recurring() ? null : asked;
    }
}
