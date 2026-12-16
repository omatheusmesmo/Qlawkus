package dev.omatheusmesmo.qlawkus.messaging.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ApprovalCardUpdaterTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final ApprovalRequest PENDING = new ApprovalRequest(ID, "sendEmail", "{}", "hash",
            "send mail", "discord:7", "discord", "7", ApprovalStatus.PENDING, NOW, NOW.plusSeconds(3600), null,
            null, null);
    private static final MessageCard PROMPT = ApprovalCards.prompt(PENDING);

    private NotificationService notifications;
    private ApprovalCardUpdater updater;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        when(notifications.updateCard(anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(Uni.createFrom().voidItem());
        updater = new ApprovalCardUpdater(notifications);
    }

    @Test
    void aDecisionEditsTheCardThatAskedForItInPlaceWithoutItsButtons() {
        updater.shown(new ApprovalPromptEvent("discord", "7", ID, PROMPT), "m1");

        updater.update(PENDING.settle(ApprovalStatus.DENIED, "denied"));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications).updateCard(eq("discord"), eq("7"), eq("m1"), card.capture(), any());
        assertEquals(CardState.DONE, card.getValue().state());
        assertEquals(PROMPT.title(), card.getValue().title());
        assertTrue(card.getValue().actions().isEmpty());
    }

    @Test
    void aPortuguesePromptIsSettledInPortuguese() {
        MessageCard portuguese = ApprovalCards.prompt(PENDING, Optional.empty(), "", "pt");
        updater.shown(new ApprovalPromptEvent("discord", "7", ID, portuguese, Optional.empty(), null, "pt"),
                "m1");

        updater.update(PENDING.settle(ApprovalStatus.DENIED, "denied"));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications).updateCard(eq("discord"), eq("7"), eq("m1"), card.capture(), any());
        assertEquals("Negado, então nada foi executado.", card.getValue().lines().get(1).value());
    }

    @Test
    void anApprovedRequestShowsRunningAndThenItsOutcome() {
        updater.shown(new ApprovalPromptEvent("discord", "7", ID, PROMPT), "m1");

        updater.update(PENDING.settle(ApprovalStatus.EXECUTING, "running"));
        updater.update(PENDING.settle(ApprovalStatus.EXECUTED, "done"));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications, times(2)).updateCard(eq("discord"), eq("7"), eq("m1"), card.capture(), any());
        assertEquals(CardState.WORKING, card.getAllValues().get(0).state());
        assertEquals(CardState.DONE, card.getAllValues().get(1).state());
    }

    @Test
    void aRunningNoticeThatArrivesAfterTheOutcomeDoesNotTurnTheCardBack() {
        updater.shown(new ApprovalPromptEvent("discord", "7", ID, PROMPT), "m1");

        updater.update(PENDING.settle(ApprovalStatus.EXECUTED, "done"));
        updater.update(PENDING.settle(ApprovalStatus.EXECUTING, "running"));

        verify(notifications, times(1)).updateCard(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void aRequestWhoseCardWasNeverSeenHereEditsNothing() {
        updater.update(PENDING.settle(ApprovalStatus.DENIED, "denied"));

        verify(notifications, never()).updateCard(anyString(), anyString(), anyString(), any(), any());
    }
}
