package dev.omatheusmesmo.qlawkus.redaction;

import java.util.Optional;

import dev.langchain4j.exception.NonRetriableException;

/**
 * A request was not sent because its sensitive values could not be hidden. Another attempt or another provider would
 * have the same text to hide, so nothing retries it. The message is for the owner and never holds the text.
 */
public class RedactionFailedException extends NonRetriableException {

    RedactionFailedException(String reason, Throwable cause) {
        super("I did not send this to the model provider, because I could not hide the sensitive values in it: " + reason
                + ". Check the patterns in qlawkus.redaction.patterns, or raise qlawkus.redaction.budget.", cause);
    }

    /** The redaction failure among the causes of {@code failure}, when there is one. */
    public static Optional<RedactionFailedException> in(Throwable failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof RedactionFailedException redaction) {
                return Optional.of(redaction);
            }
            cause = cause.getCause() == cause ? null : cause.getCause();
        }
        return Optional.empty();
    }
}
