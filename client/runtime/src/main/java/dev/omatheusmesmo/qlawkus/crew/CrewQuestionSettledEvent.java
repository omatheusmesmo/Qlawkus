package dev.omatheusmesmo.qlawkus.crew;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Fired when a worker question is settled (answered, timed out, refused, or cancelled) so the messaging layer
 * can update the question card in place and remove its buttons. Message reference fields are populated when a
 * restart settles a question from the stored crew board.
 */
public record CrewQuestionSettledEvent(String questionId, MessageCard settledCard,
        String providerId, String chatId, String messageId) {

    public CrewQuestionSettledEvent(String questionId, MessageCard settledCard) {
        this(questionId, settledCard, null, null, null);
    }

    public boolean hasMessageRef() {
        return providerId != null && !providerId.isBlank()
                && chatId != null && !chatId.isBlank()
                && messageId != null && !messageId.isBlank();
    }
}
