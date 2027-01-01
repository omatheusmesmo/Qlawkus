package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;

class ChatTiersTest {

    @Test
    void anAbsentTierLeavesTheDefaultChain() {
        ChatTiers tiers = tiers(List.of("primary", "secondary", "fallback"), false, true);

        assertEquals(Optional.empty(), tiers.accept(null));
        assertEquals(Optional.empty(), tiers.accept("  "));
    }

    @Test
    void aPermittedFallbackIsAccepted() {
        ChatTiers tiers = tiers(List.of("primary", "fallback"), false, true);

        assertEquals(Optional.of("fallback"), tiers.accept("Fallback"));
        assertEquals(List.of("primary", "fallback"), tiers.permitted());
    }

    @Test
    void anUnknownTierIsABadRequest() {
        ChatTiers tiers = tiers(List.of("primary", "fallback"), false, true);

        ChatTierRejected rejected = assertThrows(ChatTierRejected.class, () -> tiers.accept("turbo"));

        assertEquals(Response.Status.BAD_REQUEST, rejected.status());
        assertTrue(rejected.getMessage().contains("Unknown model tier"));
        assertTrue(rejected.getMessage().contains("turbo"));
    }

    @Test
    void aTierTheOwnerDidNotPermitIsForbidden() {
        ChatTiers tiers = tiers(List.of("primary"), false, true);

        ChatTierRejected rejected = assertThrows(ChatTierRejected.class, () -> tiers.accept("fallback"));

        assertEquals(Response.Status.FORBIDDEN, rejected.status());
        assertTrue(rejected.getMessage().contains("not permitted"));
        assertTrue(rejected.getMessage().contains("fallback"));
    }

    @Test
    void secondaryIsRefusedWhenItIsNotConfigured() {
        ChatTiers tiers = tiers(List.of("primary", "secondary", "fallback"), false, true);

        ChatTierRejected rejected = assertThrows(ChatTierRejected.class, () -> tiers.accept("secondary"));

        assertEquals(Response.Status.CONFLICT, rejected.status());
        assertTrue(rejected.getMessage().contains("not configured"));
        assertEquals(List.of("primary", "fallback"), tiers.permitted());
    }

    private static ChatTiers tiers(List<String> allowed, boolean secondary, boolean fallback) {
        ModelFallbackConfig config = mock(ModelFallbackConfig.class);
        when(config.chatTiers()).thenReturn(allowed);
        when(config.secondaryEnabled()).thenReturn(secondary);
        when(config.fallbackEnabled()).thenReturn(fallback);
        return new ChatTiers(config);
    }
}
