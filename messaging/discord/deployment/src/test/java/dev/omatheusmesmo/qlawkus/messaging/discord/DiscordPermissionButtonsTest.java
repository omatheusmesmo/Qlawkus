package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DiscordPermissionButtonsTest {

    private MessagingAuthService auth;

    @BeforeEach
    void setUp() {
        auth = mock(MessagingAuthService.class);
    }

    @Test
    void anAllowlistedPressRunsTheLiveCellCycleCommandAsThePressingUser() {
        when(auth.isAuthorized(any())).thenReturn(true);

        DiscordApprovalButtons.Press press = DiscordPermissionButtons.classify("qp:c:calendar:delete", "9", "7",
                auth);

        assertEquals(DiscordApprovalButtons.Outcome.DECIDE, press.outcome());
        assertEquals("/permissions cycle calendar delete", press.command().text());
        assertEquals("discord", press.command().providerId());
        assertEquals("9", press.command().chatId());
        assertEquals("7", press.command().userId());
    }

    @Test
    void aPressOutsideTheAllowlistIsRejectedWithoutACommand() {
        when(auth.isAuthorized(any())).thenReturn(false);

        DiscordApprovalButtons.Press press = DiscordPermissionButtons.classify("qp:p:readonly", "9", "666", auth);

        assertEquals(DiscordApprovalButtons.Outcome.REJECT, press.outcome());
        assertNull(press.command());
    }

    @Test
    void aMalformedPermissionPayloadIsIgnoredWithoutCheckingTheAllowlist() {
        DiscordApprovalButtons.Press press = DiscordPermissionButtons.classify("qp:c:calendar:unknown", "9", "7",
                auth);

        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, press.outcome());
        assertNull(press.command());
        verify(auth, never()).isAuthorized(any());
    }
}
