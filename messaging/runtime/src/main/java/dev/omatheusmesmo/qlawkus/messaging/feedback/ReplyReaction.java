package dev.omatheusmesmo.qlawkus.messaging.feedback;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.feedback.Rating;

/**
 * Someone changed their reaction to a message. A thumb up or down is a rating; any other reaction is none.
 *
 * @param given the rating the message has from now on, or empty when a reaction was taken away
 * @param taken the rating that was taken away, or empty when the platform does not say which one it was
 */
public record ReplyReaction(String providerId, String chatId, String userId, String messageId, Optional<Rating> given,
        Optional<Rating> taken) {

    /** What the thumb of a platform means: the emoji itself, in any skin tone, or its name on Slack. */
    public static Optional<Rating> ratingOf(String emoji) {
        if (emoji == null) {
            return Optional.empty();
        }
        String plain = emoji.replaceAll("[\\x{1F3FB}-\\x{1F3FF}\\x{FE0F}]|::skin-tone-\\d", "");
        return switch (plain) {
            case "\uD83D\uDC4D", "+1", "thumbsup" -> Optional.of(Rating.HELPFUL);
            case "\uD83D\uDC4E", "-1", "thumbsdown" -> Optional.of(Rating.NOT_HELPFUL);
            default -> Optional.empty();
        };
    }
}
