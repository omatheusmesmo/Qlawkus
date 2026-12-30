package dev.omatheusmesmo.qlawkus.agent;

/**
 * What a turn answered.
 *
 * @param turnId the turn the conversation holds this reply under, see {@link TurnId}, or {@code null} when it holds none,
 *        as when the text only says why the turn failed
 */
public record TurnReply(String text, String turnId) {

    /** A text for the owner that no stored turn has as its reply. */
    public static TurnReply notice(String text) {
        return new TurnReply(text, null);
    }
}
