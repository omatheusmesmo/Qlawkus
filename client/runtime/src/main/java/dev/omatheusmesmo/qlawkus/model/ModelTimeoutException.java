package dev.omatheusmesmo.qlawkus.model;

import java.net.SocketTimeoutException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import jakarta.ws.rs.ProcessingException;

/**
 * A model call that was cut off by the client timeout. The REST client reports it as a {@code
 * ProcessingException}, the same class it uses for a refused connection, so the guards cannot tell
 * the two apart by type; {@link #guarding} reads the cause chain once at the call and rethrows this
 * type, which the retry aborts on. A timeout is not retried on the same tier because the endpoint
 * already held the call for the whole timeout, and a second wait of the same length rarely ends
 * differently. It still counts for the circuit breaker, so a model that keeps timing out is taken
 * out of the path.
 */
public final class ModelTimeoutException extends RuntimeException {

    ModelTimeoutException(Throwable cause) {
        super("The model did not answer within its timeout", cause);
    }

    /**
     * Whether {@code failure} or one of its causes is a timeout. An {@link InterruptedException} counts only
     * under a {@link ProcessingException}: the native image reports the client timeout as an interrupted wait
     * inside the REST client, whereas an interrupt of the thread itself (a shutdown) is not the model's fault.
     */
    public static boolean isTimeout(Throwable failure) {
        boolean interrupted = false;
        boolean fromClient = false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ModelTimeoutException || cause instanceof TimeoutException
                    || cause instanceof SocketTimeoutException) {
                return true;
            }
            interrupted |= cause instanceof InterruptedException;
            fromClient |= cause instanceof ProcessingException;
            if (cause.getCause() == cause) {
                break;
            }
        }
        return interrupted && fromClient;
    }

    /** Runs {@code call}, rethrowing a failure caused by a timeout as a {@link ModelTimeoutException}. */
    static <T> T guarding(Supplier<T> call) {
        try {
            return call.get();
        } catch (ModelTimeoutException | AbandonedCallException known) {
            throw known;
        } catch (RuntimeException failure) {
            if (isTimeout(failure)) {
                throw new ModelTimeoutException(failure);
            }
            throw failure;
        }
    }
}
