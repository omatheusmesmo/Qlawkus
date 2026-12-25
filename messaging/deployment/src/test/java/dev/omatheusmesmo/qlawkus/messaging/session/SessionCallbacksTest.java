package dev.omatheusmesmo.qlawkus.messaging.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

class SessionCallbacksTest {

    @Test
    void resumePayloadAndCommandRoundTrip() {
        String id = "task-550e8400-e29b-41d4-a716-446655440000";
        String payload = SessionCallbacks.resumePayload(id).orElseThrow();

        MessagingMessage command = SessionCallbacks.toCommand("discord", "9", "7", payload).orElseThrow();

        assertEquals("/resume " + id, command.text());
        assertEquals("discord", command.providerId());
        assertEquals("9", command.chatId());
        assertEquals("7", command.userId());
    }

    @Test
    void malformedPayloadsAreIgnored() {
        assertTrue(SessionCallbacks.resumePayload("").isEmpty());
        assertFalse(SessionCallbacks.toCommand("telegram", "c", "u", "sc:r:").isPresent());
        assertFalse(SessionCallbacks.toCommand("telegram", "c", "u", "qp:c:calendar:read").isPresent());
    }
}
