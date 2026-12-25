package dev.omatheusmesmo.qlawkus.model;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import jakarta.ws.rs.WebApplicationException;

import dev.langchain4j.exception.HttpException;
import dev.omatheusmesmo.qlawkus.logging.Problems;

/**
 * A model call refused because the provider's function is not serving, which some providers answer as
 * a client error. NVIDIA's hosted API reports a function in the {@code DEGRADED} state as HTTP 400, and
 * langchain4j maps a 400 to a {@code NonRetriableException}, which the guards skip on purpose: a
 * malformed request cannot succeed the second time. A degraded function can, and the owner is down
 * until it does, so {@link #guarding} reads the answer once at the call and rethrows this plain
 * exception, which the retry, the circuit breaker and the fallback treat like any other transient
 * failure.
 *
 * <p>
 * Only a client error status whose text carries one of {@link #MARKERS} counts. The text is matched,
 * never repeated.
 */
public final class ProviderUnavailableException extends RuntimeException {

    /** Lower case phrases a provider uses to say the function or model is not serving. */
    static final List<String> MARKERS = List.of("degraded function");

    ProviderUnavailableException(Throwable cause) {
        super("The model provider reports the function as unavailable", answerOf(cause));
    }

    /** Whether {@code failure} is a client error whose text, anywhere in the cause chain, names an outage. */
    public static boolean isUnavailable(Throwable failure) {
        Integer status = Problems.httpStatus(failure);
        if (status == null || status < 400 || status >= 500) {
            return false;
        }
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ProviderUnavailableException || namesOutage(cause.getMessage())) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    /** Runs {@code call}, rethrowing a failure that names a provider outage as a {@link ProviderUnavailableException}. */
    static <T> T guarding(Supplier<T> call) {
        try {
            return call.get();
        } catch (ProviderUnavailableException outage) {
            throw outage;
        } catch (RuntimeException failure) {
            if (isUnavailable(failure)) {
                throw new ProviderUnavailableException(failure);
            }
            throw failure;
        }
    }

    /**
     * The provider's own answer, without the {@code NonRetriableException} langchain4j wrapped it in: the
     * fault tolerance policies read the whole cause chain, so keeping that wrapper would still skip the
     * retry and the fallback.
     */
    private static Throwable answerOf(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpException || cause instanceof WebApplicationException) {
                return cause;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return null;
    }

    private static boolean namesOutage(String message) {
        if (message == null) {
            return false;
        }
        String text = message.toLowerCase(Locale.ROOT);
        return MARKERS.stream().anyMatch(text::contains);
    }
}
