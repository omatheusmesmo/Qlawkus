package dev.omatheusmesmo.qlawkus.crew;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Fired when a worker question is settled (answered, timed out, refused, or cancelled) so the messaging layer
 * can update the question card in place and remove its buttons.
 */
public record CrewQuestionSettledEvent(String questionId, MessageCard settledCard) {
}
