package dev.omatheusmesmo.qlawkus.model;

import java.util.Set;
import java.util.function.Supplier;

import dev.langchain4j.exception.HttpException;

/**
 * The primary provider answered that it does not serve the model (HTTP 404 or 410). Asking again cannot help, but
 * the next tier is another model, so unlike a rejected key (which the secondary shares) this goes on to it and
 * counts for the circuit breaker.
 *
 * <p>
 * langchain4j maps both answers to a {@code NonRetriableException}, and the fault tolerance policies read the
 * whole cause chain, so that exception is kept in {@link #refusal()} and only the provider's
 * {@link HttpException} is the cause.
 */
final class MissingModelException extends RuntimeException {

    private static final Set<Integer> STATUSES = Set.of(404, 410);

    private final RuntimeException refusal;

    private MissingModelException(RuntimeException refusal, HttpException answer) {
        super("The model provider does not serve the model", answer);
        this.refusal = refusal;
    }

    /** What the model client threw, for the caller to see when no other tier answers. */
    RuntimeException refusal() {
        return refusal;
    }

    static boolean isMissingModel(Integer status) {
        return status != null && STATUSES.contains(status);
    }

    /** Runs {@code call}, rethrowing a 404 or 410 from the provider as a {@link MissingModelException}. */
    static <T> T guarding(Supplier<T> call) {
        try {
            return call.get();
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof HttpException answer && isMissingModel(answer.statusCode())) {
                    throw new MissingModelException(failure, answer);
                }
                if (cause.getCause() == cause) {
                    break;
                }
            }
            throw failure;
        }
    }
}
