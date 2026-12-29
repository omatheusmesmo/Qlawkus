package dev.omatheusmesmo.qlawkus.http;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.egress.EgressRefusedException;

/**
 * Shared body for a REST client's {@code @io.quarkus.rest.client.reactive.ClientExceptionMapper}
 * method: classify a non-2xx response as transient (429, 5xx) or permanent (everything else).
 * Returning {@code null} for a permanent failure lets Quarkus's default exception mapping apply, so
 * the caller still sees the real status and body - only the retry decision is centralized here.
 */
public final class HttpRetryClassifier {

    private HttpRetryClassifier() {
    }

    public static RuntimeException classify(Response response) {
        int status = response.getStatus();
        if (status == 429 || status >= 500) {
            return new TransientHttpException(status, response.getStatusInfo().getReasonPhrase());
        }
        return null;
    }

    /**
     * For a request that got no answer: worth another attempt, unless the agent itself did not send it because the host
     * is not on the list of the owner.
     */
    public static RuntimeException unanswered(String message, ProcessingException failure) {
        return EgressRefusedException.in(failure).<RuntimeException> map(refusal -> refusal)
                .orElseGet(() -> new TransientHttpException(message, failure));
    }
}
