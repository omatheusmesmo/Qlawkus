package dev.omatheusmesmo.qlawkus.card;

/** Asks messaging to deliver a system card. Only a successful send acknowledges delivery to the sender. */
public record MessageCardReadyEvent(String providerId, String chatId, MessageCard card, Runnable onDelivered) {

    public MessageCardReadyEvent(String providerId, String chatId, MessageCard card) {
        this(providerId, chatId, card, () -> {
        });
    }
}
