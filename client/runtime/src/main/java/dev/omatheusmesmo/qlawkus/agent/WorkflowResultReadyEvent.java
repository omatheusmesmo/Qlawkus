package dev.omatheusmesmo.qlawkus.agent;

import java.util.UUID;

/**
 * A reply to deliver to the owner. {@code threadId} is the thread of {@code chatId} the reply belongs in, or
 * {@code null} when it goes to the chat itself; a channel that cannot reach the thread answers in the chat.
 */
public record WorkflowResultReadyEvent(
        String providerId,
        String chatId,
        String threadId,
        String response,
        String taskId,
        UUID runId
) {
    public WorkflowResultReadyEvent(String providerId, String chatId, String response, String taskId, UUID runId) {
        this(providerId, chatId, null, response, taskId, runId);
    }

    public WorkflowResultReadyEvent(String providerId, String chatId, String response) {
        this(providerId, chatId, null, response, null, null);
    }

    public WorkflowResultReadyEvent(String providerId, String chatId, String threadId, String response) {
        this(providerId, chatId, threadId, response, null, null);
    }
}
