package dev.omatheusmesmo.qlawkus.usage;

import java.util.Optional;

import dev.langchain4j.exception.NonRetriableException;

/**
 * A model call that was not made because of the spending limit. Another attempt or another tier would spend too, so
 * nothing retries it. The message is for the owner and holds only the limit and when it starts again.
 */
public class SpendLimitReachedException extends NonRetriableException {

    public SpendLimitReachedException(String message) {
        super(message);
    }

    /** The refusal among the causes of {@code failure}, when there is one. */
    public static Optional<SpendLimitReachedException> in(Throwable failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof SpendLimitReachedException refusal) {
                return Optional.of(refusal);
            }
            cause = cause.getCause();
        }
        return Optional.empty();
    }
}
