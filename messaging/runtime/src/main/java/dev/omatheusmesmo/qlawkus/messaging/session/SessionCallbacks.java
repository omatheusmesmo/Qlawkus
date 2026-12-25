package dev.omatheusmesmo.qlawkus.messaging.session;

import java.util.Optional;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

/** Turns a session control button into the same allowlisted text command the owner can type. */
public final class SessionCallbacks {

    private static final String PREFIX = "sc";
    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    private SessionCallbacks() {
    }

    /** Payload that asks for the full text session list when the interactive list is capped. */
    public static String moreSessionsPayload() {
        return PREFIX + ":m:all";
    }

    /** Payload for resuming {@code sessionId} on inline keyboards (Discord custom id, Telegram callback data). */
    public static Optional<String> resumePayload(String sessionId) {
        if (sessionId == null || !SESSION_ID.matcher(sessionId).matches()) {
            return Optional.empty();
        }
        return Optional.of(PREFIX + ":r:" + sessionId);
    }

    /** The text command for a valid payload, or empty for an unknown or malformed button. */
    public static Optional<MessagingMessage> toCommand(String providerId, String chatId, String userId, String data) {
        if (data == null) {
            return Optional.empty();
        }
        if (moreSessionsPayload().equals(data)) {
            return Optional.of(MessagingMessage.text(providerId, chatId, userId, "/sessions all"));
        }
        String[] parts = data.split(":", 3);
        if (parts.length != 3 || !PREFIX.equals(parts[0]) || !"r".equals(parts[1])) {
            return Optional.empty();
        }
        String sessionId = parts[2];
        if (!SESSION_ID.matcher(sessionId).matches()) {
            return Optional.empty();
        }
        return Optional.of(MessagingMessage.text(providerId, chatId, userId, "/resume " + sessionId));
    }
}
