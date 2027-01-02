package dev.omatheusmesmo.qlawkus.model;

import java.util.Optional;
import java.util.Set;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.omatheusmesmo.qlawkus.logging.FailureChain;

/**
 * Thrown when a model returns no text and no tool calls with a finish reason that means the answer was cut or
 * refused ({@code LENGTH}, {@code CONTENT_FILTER} or {@code OTHER}). It is a {@link NonRetriableException} so it is
 * not retried, does not open a circuit breaker, and does not fall back to another tier.
 */
public final class IncompleteResponseException extends NonRetriableException {

    private static final long serialVersionUID = 1L;
    private static final Set<FinishReason> UNEXPECTED = Set.of(FinishReason.LENGTH, FinishReason.CONTENT_FILTER,
            FinishReason.OTHER);

    private final FinishReason finishReason;

    public IncompleteResponseException(FinishReason finishReason) {
        super(messageFor(finishReason));
        this.finishReason = finishReason;
    }

    public FinishReason finishReason() {
        return finishReason;
    }

    /** Throws when {@code response} has no text, no tool calls, and ended for an unexpected reason. */
    public static ChatResponse check(ChatResponse response) {
        return check(response, false);
    }

    /**
     * Same as {@link #check(ChatResponse)}, treating the answer as non-blank when {@code partialTextSent} is
     * {@code true} (for streamed replies that emitted text before a blank final event).
     */
    public static ChatResponse check(ChatResponse response, boolean partialTextSent) {
        if (partialTextSent || response == null || response.finishReason() == null
                || !UNEXPECTED.contains(response.finishReason())) {
            return response;
        }
        AiMessage message = response.aiMessage();
        if (message != null && message.hasToolExecutionRequests()) {
            return response;
        }
        if (message != null && message.text() != null && !message.text().isBlank()) {
            return response;
        }
        throw new IncompleteResponseException(response.finishReason());
    }

    /** The first {@link IncompleteResponseException} in {@code failure}'s cause chain, if present. */
    public static Optional<IncompleteResponseException> in(Throwable failure) {
        return FailureChain.first(failure, IncompleteResponseException.class);
    }

    private static String messageFor(FinishReason reason) {
        return switch (reason) {
            case LENGTH -> "The model stopped at its output token limit before writing a reply.";
            case CONTENT_FILTER -> "The model refused to answer this request because of its safety filter.";
            case OTHER -> "The model stopped before writing a reply (finish reason OTHER).";
            default -> "The model stopped before writing a reply (finish reason " + reason + ").";
        };
    }
}
