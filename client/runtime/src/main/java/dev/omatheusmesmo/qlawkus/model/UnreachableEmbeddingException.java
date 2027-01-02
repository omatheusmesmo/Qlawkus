package dev.omatheusmesmo.qlawkus.model;

import java.util.function.Supplier;

import dev.omatheusmesmo.qlawkus.logging.Problems;

/**
 * Nothing listens at the address of the embedding model, and a person is waiting for the reply. The waits between attempts
 * are half a minute and more, so the turn goes on without the lookup by vector instead of sitting through them. It still
 * counts for the circuit breaker. Background work has no one waiting and keeps its retries.
 */
final class UnreachableEmbeddingException extends RuntimeException {

    private UnreachableEmbeddingException(Throwable cause) {
        super("Nothing answers at the address of the embedding model", cause);
    }

    /** Runs {@code call} for {@code workload}, rethrowing a refused connection in a conversation as this exception. */
    static <T> T guarding(String workload, Supplier<T> call) {
        try {
            return call.get();
        } catch (RuntimeException failure) {
            if (WorkloadContext.INTERACTIVE.equals(workload) && Problems.unreachable(failure)) {
                throw new UnreachableEmbeddingException(failure);
            }
            throw failure;
        }
    }
}
