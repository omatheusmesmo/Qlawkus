package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.NonRetriableException;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import org.junit.jupiter.api.Test;

class ProviderUnavailableExceptionTest {

    private static final String DEGRADED_BODY =
            "{\"status\":400,\"title\":\"Bad Request\",\"detail\":\"Function id 'example': DEGRADED function cannot be invoked\"}";

    private static InvalidRequestException badRequest(String body) {
        return new InvalidRequestException(new HttpException(400, body));
    }

    @Test
    void aDegradedFunctionAnsweredAsABadRequestIsAnOutageNotAMalformedRequest() {
        assertTrue(ProviderUnavailableException.isUnavailable(badRequest(DEGRADED_BODY)));
    }

    @Test
    void theMarkerIsMatchedWhateverItsCase() {
        assertTrue(ProviderUnavailableException.isUnavailable(badRequest("function is Degraded Function now")));
    }

    @Test
    void anOrdinaryBadRequestStaysPermanent() {
        assertFalse(ProviderUnavailableException.isUnavailable(badRequest("{\"detail\":\"messages must not be empty\"}")));
    }

    @Test
    void theMarkerWithoutAClientErrorStatusIsNotAnOutageSignal() {
        assertFalse(ProviderUnavailableException.isUnavailable(new HttpException(200, DEGRADED_BODY)));
        assertFalse(ProviderUnavailableException.isUnavailable(new IllegalStateException(DEGRADED_BODY)));
    }

    @Test
    void guardingRethrowsAnOutageAsATypeTheRetryAndTheFallbackAccept() {
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> ProviderUnavailableException.guarding(() -> {
            throw badRequest(DEGRADED_BODY);
        }));

        assertInstanceOf(ProviderUnavailableException.class, thrown);
        assertFalse(thrown instanceof NonRetriableException);
        assertInstanceOf(HttpException.class, thrown.getCause());
        assertEquals(400, Problems.httpStatus(thrown));
    }

    @Test
    void guardingRethrowsAnOrdinaryFailureUnchanged() {
        RuntimeException failure = badRequest("{\"detail\":\"messages must not be empty\"}");

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> ProviderUnavailableException.guarding(() -> {
            throw failure;
        }));

        assertSame(failure, thrown);
    }
}
