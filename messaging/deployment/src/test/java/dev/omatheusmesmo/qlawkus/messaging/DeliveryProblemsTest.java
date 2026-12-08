package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.Optional;

import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.Test;

class DeliveryProblemsTest {

    @Test
    void aRejectedBotTokenNamesTheTokenForUnauthorizedAndForbidden() {
        assertEquals("Check the Discord bot token.",
                DeliveryProblems.action("discord", new IllegalStateException(), Optional.of(new DeliveryFailure(401, null))));
        assertEquals("Check the Telegram bot token.",
                DeliveryProblems.action("telegram", new WebApplicationException(403), Optional.empty()));
    }

    @Test
    void aRateLimitGetsNoActionBecauseTheRetriesAreSpentBeforeTheLine() {
        assertEquals("", DeliveryProblems.action("telegram", new WebApplicationException(429), Optional.empty()));
    }

    @Test
    void aRefusedConnectionOrUnknownHostNamesTheNetwork() {
        assertEquals("Check network access to Discord.",
                DeliveryProblems.action("discord", new ConnectException("Connection refused"), Optional.empty()));
        assertEquals("Check network access to Telegram.",
                DeliveryProblems.action("telegram", new IllegalStateException(new UnknownHostException("api.telegram.org")),
                        Optional.empty()));
    }

    @Test
    void aFailureWithNoKnownCauseGetsNoAction() {
        assertEquals("", DeliveryProblems.action("telegram", new IllegalStateException("opaque"), Optional.empty()));
        assertEquals("", DeliveryProblems.action("telegram", new WebApplicationException(500), Optional.empty()));
    }

    @Test
    void theExplanationJoinsTheCauseAndTheAction() {
        assertEquals("WebApplicationException, HTTP 401. Check the Telegram bot token.",
                DeliveryProblems.explain("telegram", new WebApplicationException("rejected", 401), Optional.empty()));
    }

    @Test
    void aProviderStatusAndCodeFillInTheCauseWhenTheFailureHasNoWebResponse() {
        assertEquals("IllegalStateException, HTTP 403, 50013. Check the Discord bot token.",
                DeliveryProblems.explain("discord", new IllegalStateException("opaque"),
                        Optional.of(new DeliveryFailure(403, "50013"))));
    }

    @Test
    void anUnknownFailureEndsTheExplanationWithItsCause() {
        assertEquals("IllegalStateException.",
                DeliveryProblems.explain("telegram", new IllegalStateException("opaque"), Optional.empty()));
    }
}
