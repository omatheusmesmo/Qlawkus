package dev.omatheusmesmo.qlawkus.crew;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Delivered to the chat that started a crew when a worker asks the owner a question via {@code askOwner}.
 * Platforms with native buttons render the options with {@code qc:<questionId>:<n>} callbacks; all platforms
 * disable link previews and escape the untrusted question text.
 */
public record CrewQuestionPromptEvent(String providerId, String chatId, String crewId, String questionId,
        MessageCard card) {
}
