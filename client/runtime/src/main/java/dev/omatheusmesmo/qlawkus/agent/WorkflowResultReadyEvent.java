package dev.omatheusmesmo.qlawkus.agent;

import java.util.UUID;

/**
 * A message to deliver to the owner. {@code origin} decides whether it may wait, see {@link MessageOrigin}.
 * {@code threadId} is the thread of {@code chatId} the message belongs in, or {@code null} when it goes to the chat
 * itself; a channel that cannot reach the thread answers in the chat.
 */
public record WorkflowResultReadyEvent(
        MessageOrigin origin,
        String providerId,
        String chatId,
        String threadId,
        String response,
        String taskId,
        UUID runId) {

    public WorkflowResultReadyEvent(MessageOrigin origin, String providerId, String chatId, String response) {
        this(origin, providerId, chatId, null, response, null, null);
    }

    public WorkflowResultReadyEvent(MessageOrigin origin, String providerId, String chatId, String threadId,
            String response) {
        this(origin, providerId, chatId, threadId, response, null, null);
    }
}
