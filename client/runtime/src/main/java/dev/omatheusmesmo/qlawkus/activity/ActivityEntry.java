package dev.omatheusmesmo.qlawkus.activity;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * One completed background run in the agent's activity timeline. Holds identifiers, timing,
 * outcome, and destination only: never prompts, task instructions, arguments, or replies.
 */
public record ActivityEntry(
        Instant when,
        ActivityKind kind,
        String name,
        String outcome,
        long durationMs,
        String destination,
        String conversationId
) {

    public static final int MAX_NAME_CHARS = 255;
    public static final int MAX_OUTCOME_CHARS = 64;
    public static final int MAX_DESTINATION_CHARS = 255;
    public static final int MAX_CONVERSATION_CHARS = 255;

    public ActivityEntry {
        Objects.requireNonNull(when, "when must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        name = requiredBounded(name, "name", MAX_NAME_CHARS);
        outcome = requiredBounded(outcome, "outcome", MAX_OUTCOME_CHARS).toLowerCase(Locale.ROOT);
        durationMs = Math.max(0L, durationMs);
        destination = optionalBounded(destination, MAX_DESTINATION_CHARS);
        conversationId = optionalBounded(conversationId, MAX_CONVERSATION_CHARS);
    }

    private static String requiredBounded(String value, String field, int maxChars) {
        String normalized = optionalBounded(value, maxChars);
        if (normalized == null) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return normalized;
    }

    private static String optionalBounded(String value, int maxChars) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxChars ? trimmed : trimmed.substring(0, maxChars);
    }
}
