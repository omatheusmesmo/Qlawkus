package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import discord4j.discordjson.json.ComponentData;

class DiscordApprovalButtonsTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";

    private MessagingAuthService auth;

    @BeforeEach
    void setUp() {
        auth = mock(MessagingAuthService.class);
    }

    @Test
    void thePromptRowHoldsAnApproveAndADenyButtonWithTheCallbackPayloads() {
        ComponentData row = DiscordApprovalButtons.componentRow(List.of(
                new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE),
                new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE)));

        List<ComponentData> buttons = row.components().get();
        assertEquals(2, buttons.size());
        assertEquals(ApprovalCallbacks.approve(ID), buttons.get(0).customId().get());
        assertEquals(ApprovalCallbacks.deny(ID), buttons.get(1).customId().get());
        assertEquals("Approve", buttons.get(0).label().get().orElseThrow());
        assertEquals("Deny", buttons.get(1).label().get().orElseThrow());
    }

    @Test
    void aGrantablePromptRowHoldsTheGrantButtonToo() {
        ComponentData row = DiscordApprovalButtons.componentRow(List.of(
                new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE),
                new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE),
                new CardAction("Allow for 1 h", ApprovalCards.grantPayload(ID), "/approve " + ID + " grant",
                        CardTone.NEUTRAL)));

        List<ComponentData> buttons = row.components().get();
        assertEquals(3, buttons.size());
        assertEquals(ApprovalCallbacks.grant(ID), buttons.get(2).customId().get());
        assertEquals("Allow for 1 h", buttons.get(2).label().get().orElseThrow());
    }

    @Test
    void anAllowlistedUsersGrantPressIsTheTypedApproveCommandThatAlsoGrants() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.Press press = DiscordApprovalButtons.classify(ApprovalCallbacks.grant(ID), "9", "7", auth);

        assertEquals(DiscordApprovalButtons.Outcome.DECIDE, press.outcome());
        assertEquals("/approve " + ID + " grant", press.command().text());
        assertEquals("7", press.command().userId());
    }

    @Test
    void anAllowlistedUsersApprovePressIsTheTypedApproveCommandFromThatUser() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.Press press = DiscordApprovalButtons.classify(ApprovalCallbacks.approve(ID), "9", "7", auth);

        assertEquals(DiscordApprovalButtons.Outcome.DECIDE, press.outcome());
        MessagingMessage command = press.command();
        assertEquals("/approve " + ID, command.text());
        assertEquals("discord", command.providerId());
        assertEquals("9", command.chatId());
        assertEquals("7", command.userId());
    }

    @Test
    void aDenyPressIsTheTypedDenyCommand() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.Press press = DiscordApprovalButtons.classify(ApprovalCallbacks.deny(ID), "9", "7", auth);

        assertEquals("/deny " + ID, press.command().text());
    }

    @Test
    void aPressByAUserOutsideTheAllowlistIsRejectedAndCarriesNoCommand() {
        when(auth.mayCommand(any())).thenReturn(false);

        DiscordApprovalButtons.Press press = DiscordApprovalButtons.classify(ApprovalCallbacks.approve(ID), "9", "666", auth);

        assertEquals(DiscordApprovalButtons.Outcome.REJECT, press.outcome());
        assertNull(press.command());
    }

    @Test
    void theAllowlistIsAskedAboutThePressingUserNotAboutThePromptsRecipient() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.classify(ApprovalCallbacks.approve(ID), "9", "7", auth);

        ArgumentCaptor<MessagingMessage> asked = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(auth).mayCommand(asked.capture());
        assertEquals("7", asked.getValue().userId());
        assertEquals("discord", asked.getValue().providerId());
    }

    @Test
    void aButtonThisFeatureDidNotCreateOrAForgedPayloadIsIgnoredWithoutAskingTheAllowlist() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals(DiscordApprovalButtons.Outcome.IGNORE,
                DiscordApprovalButtons.classify("poll:vote:1", "9", "7", auth).outcome());
        assertEquals(DiscordApprovalButtons.Outcome.IGNORE,
                DiscordApprovalButtons.classify("qa:approve:forged", "9", "7", auth).outcome());
        assertEquals(DiscordApprovalButtons.Outcome.IGNORE,
                DiscordApprovalButtons.classify("qa:grant:forged", "9", "7", auth).outcome());
        verify(auth, never()).mayCommand(any());
    }
}
