package dev.omatheusmesmo.qlawkus.triggers;

import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.ACCEPTED;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.NO_DESTINATION;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerDecision.UNAUTHORIZED;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.NAME;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.PROMPT;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.SECRET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.triggers.TriggersConfig.NamedTrigger;

class TriggerRunTest {

    private static final byte[] BODY = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);

    private final AtomicReference<TriggerTurn.Request> seen = new AtomicReference<>();

    @Test
    void theRightSecretStartsATurnWithTheFramedBodyAndTheRunId() {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(SECRET, 16384, 6), AutonomyGate.OPEN,
                seen::set);

        TriggerResult result = ingress.accept(NAME, "Bearer " + SECRET, null, BODY);

        assertEquals(ACCEPTED, result.decision());
        TriggerTurn.Request request = seen.get();
        assertNotNull(result.runId());
        assertEquals(result.runId(), request.runId());
        assertEquals(NAME, request.name());
        assertEquals("telegram", request.destination().providerId());
        assertEquals("chat-1", request.destination().chatId());
        assertTrue(request.prompt().contains("<external-data kind=\"trigger\""));
        assertTrue(request.prompt().contains("{\"ok\":true}"));
        assertFalse(request.prompt().contains(SECRET));
    }

    @Test
    void aWrongSecretNeverReachesTheTurn() {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(SECRET, 16384, 6), AutonomyGate.OPEN,
                seen::set);

        assertEquals(UNAUTHORIZED, ingress.accept(NAME, "Bearer other-secret", null, BODY).decision());
        assertNull(seen.get());
    }

    @Test
    void anUnknownNameNeverReachesTheTurn() {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(SECRET, 16384, 6), AutonomyGate.OPEN,
                seen::set);

        assertEquals(UNAUTHORIZED, ingress.accept("missing", "Bearer " + SECRET, null, BODY).decision());
        assertNull(seen.get());
    }

    @Test
    void aTriggerWithoutASecretNeverReachesTheTurn() {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(null, 16384, 6), AutonomyGate.OPEN,
                seen::set);

        assertEquals(UNAUTHORIZED, ingress.accept(NAME, "Bearer " + SECRET, null, BODY).decision());
        assertNull(seen.get());
    }

    @Test
    void anHmacTriggerIsStartedByTheSignatureOverTheBodyItWasSent() {
        NamedTrigger trigger = new TriggerFixture.Named(PROMPT, Optional.of("telegram"), Optional.of(SECRET),
                TriggerAuthMode.HMAC, 16384, 6);
        TriggerIngress ingress = TriggerFixture.ingress(trigger, AutonomyGate.OPEN, seen::set);

        assertEquals(UNAUTHORIZED,
                ingress.accept(NAME, null, TriggerAuth.sign(SECRET, "other-body".getBytes(StandardCharsets.UTF_8)), BODY)
                        .decision());
        assertNull(seen.get());
        assertEquals(ACCEPTED, ingress.accept(NAME, null, TriggerAuth.sign(SECRET, BODY), BODY).decision());
    }

    @Test
    void withoutAProviderTheMostRecentOwnerChatReceivesTheReply() {
        NamedTrigger trigger = new TriggerFixture.Named(PROMPT, Optional.empty(), Optional.of(SECRET),
                TriggerAuthMode.BEARER, 16384, 6);
        TriggerIngress ingress = TriggerFixture.ingress(trigger, AutonomyGate.OPEN,
                new TriggerFixture.Owners("discord", Set.of("telegram", "discord")), seen::set);

        assertEquals(ACCEPTED, ingress.accept(NAME, "Bearer " + SECRET, null, BODY).decision());
        assertEquals("discord", seen.get().destination().providerId());
    }

    @Test
    void aProviderWithNoKnownChatStartsNothingAndLeavesTheTriggerFree() {
        TriggerIngress ingress = TriggerFixture.ingress(TriggerFixture.trigger(SECRET, 16384, 6), AutonomyGate.OPEN,
                new TriggerFixture.Owners("discord", Set.of("discord")), seen::set);

        assertEquals(NO_DESTINATION, ingress.accept(NAME, "Bearer " + SECRET, null, BODY).decision());
        assertEquals(NO_DESTINATION, ingress.accept(NAME, "Bearer " + SECRET, null, BODY).decision());
        assertNull(seen.get());
    }
}
