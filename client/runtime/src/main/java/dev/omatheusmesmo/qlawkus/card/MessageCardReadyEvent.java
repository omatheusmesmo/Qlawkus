package dev.omatheusmesmo.qlawkus.card;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;

/**
 * Asks messaging to deliver a system card. {@code origin} decides whether it may wait. {@code onDelivered} runs once the
 * card was sent, or once it is saved to be sent later; a failed send runs nothing.
 */
public record MessageCardReadyEvent(MessageOrigin origin, String providerId, String chatId, MessageCard card,
        Runnable onDelivered) {

    public MessageCardReadyEvent(MessageOrigin origin, String providerId, String chatId, MessageCard card) {
        this(origin, providerId, chatId, card, () -> {
        });
    }
}
