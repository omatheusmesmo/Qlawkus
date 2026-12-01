package dev.omatheusmesmo.qlawkus.card;

/** Asks the messaging layer to deliver a system card to the chat it came from. */
public record MessageCardReadyEvent(String providerId, String chatId, MessageCard card) {
}
