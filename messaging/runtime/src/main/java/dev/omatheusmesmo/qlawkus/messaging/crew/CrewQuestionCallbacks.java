package dev.omatheusmesmo.qlawkus.messaging.crew;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

/**
 * Callback protocol for worker question buttons ({@code qc:<questionId>:<optionIndex>}). A button press turns
 * into an internal {@code /qc <questionId> <optionIndex>} message from the pressing user and goes through the
 * orchestrator allowlist before reaching {@link CrewCommands}.
 */
public final class CrewQuestionCallbacks {

    public static final String PREFIX = "qc:";
    private static final Pattern QUESTION_ID = Pattern.compile("[0-9a-f]{16}");
    private static final Pattern PAYLOAD = Pattern.compile("qc:([0-9a-f]{16}):([0-9]{1,2})");

    private CrewQuestionCallbacks() {
    }

    /** Returns the callback payload for option {@code optionIndex} of {@code questionId}. */
    public static String payload(String questionId, int optionIndex) {
        return PREFIX + questionId + ":" + optionIndex;
    }

    /** Returns whether {@code id} is a valid 16-hex worker question identifier. */
    public static boolean isValidId(String id) {
        return id != null && QUESTION_ID.matcher(id).matches();
    }

    /** Turns a pressed question button payload into the command message for the pressing user, or empty. */
    public static Optional<MessagingMessage> toCommand(String providerId, String chatId, String userId, String data) {
        if (data == null) {
            return Optional.empty();
        }
        Matcher matcher = PAYLOAD.matcher(data);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(MessagingMessage.text(providerId, chatId, userId,
                "/qc " + matcher.group(1) + " " + matcher.group(2)));
    }
}
