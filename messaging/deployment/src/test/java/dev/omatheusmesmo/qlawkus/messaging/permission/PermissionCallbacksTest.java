package dev.omatheusmesmo.qlawkus.messaging.permission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

class PermissionCallbacksTest {

    @Test
    void cellPayloadBecomesTheCycleCommandForThePressingUser() {
        String payload = PermissionCallbacks.cellPayload("google.calendar", "delete").orElseThrow();

        MessagingMessage command = PermissionCallbacks.toCommand("telegram", "chat-7", "owner-42", payload)
                .orElseThrow();
        assertEquals("/permissions cycle google.calendar delete", command.text());
        assertEquals("telegram", command.providerId());
        assertEquals("chat-7", command.chatId());
        assertEquals("owner-42", command.userId());
        assertTrue(payload.getBytes(StandardCharsets.UTF_8).length <= 64);
    }

    @Test
    void presetPayloadBecomesTheTypedPresetCommand() {
        String payload = PermissionCallbacks.presetPayload("ask-writes").orElseThrow();

        assertEquals("/permissions preset ask-writes", PermissionCallbacks.toCommand("discord", "c", "u", payload)
                .orElseThrow().text());
    }

    @Test
    void malformedAndUnknownPayloadsAreIgnored() {
        assertTrue(PermissionCallbacks.cellPayload("group-name-that-is-far-too-long-".repeat(2), "read").isEmpty());
        assertTrue(PermissionCallbacks.cellPayload("calendar", "unknown").isEmpty());
        assertFalse(PermissionCallbacks.toCommand("telegram", "c", "u", "qp:c:calendar:exec").isPresent());
        assertFalse(PermissionCallbacks.toCommand("telegram", "c", "u", "qp:p:unknown").isPresent());
        assertFalse(PermissionCallbacks.toCommand("telegram", "c", "u", "qa:approve:invalid").isPresent());
    }
}
