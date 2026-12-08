package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Optional;

import jakarta.ws.rs.WebApplicationException;

import dev.omatheusmesmo.qlawkus.logging.FailureChain;

/**
 * What a platform said about a rejected reply: the HTTP status and, where the platform's own error body was
 * read, its error code. The code is checked against the {@code Problems} allowlist before it is logged, and the
 * platform's free-text message is never kept, so it cannot reach a log line. Any field the platform did not
 * provide is {@code null}.
 */
public record DeliveryFailure(Integer httpStatus, String providerCode) {

    /** The status of a REST call the platform answered with a non-2xx, found anywhere in the cause chain. */
    public static Optional<DeliveryFailure> fromHttpStatus(Throwable failure) {
        return FailureChain.first(failure, WebApplicationException.class)
                .map(rejected -> new DeliveryFailure(rejected.getResponse().getStatus(), null));
    }
}
