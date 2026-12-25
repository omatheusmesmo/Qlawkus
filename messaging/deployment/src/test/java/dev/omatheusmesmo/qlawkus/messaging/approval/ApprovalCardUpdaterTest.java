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

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.approval.ApprovalBatchPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import io.smallrye.mutiny.Uni;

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

    private static final String ID2 = "fedcba9876543210fedcba9876543210";
    private static final String ID3 = "00112233445566778899aabbccddeeff";

    private static ApprovalRequest pending(String id) {
        return new ApprovalRequest(id, "deleteEvent", "{}", "hash" + id, "delete", "discord:7", "discord", "7",
                ApprovalStatus.PENDING, NOW, NOW.plusSeconds(3600), null, null, null);
    }

    private ApprovalBatchPromptEvent shownBatch() {
        List<ApprovalRequest> requests = List.of(pending(ID), pending(ID2), pending(ID3));
        List<MessageCard> prompts = requests.stream().map(ApprovalCards::prompt).toList();
        ApprovalBatchPromptEvent event = new ApprovalBatchPromptEvent("discord", "7", requests,
                ApprovalCards.batch(requests, prompts, null), Optional.empty(), null, null);
        updater.shownBatch(event, "m9");
        return event;
    }

    @Test
    void eachDecisionOfABatchRedrawsTheOneCardWithEveryItemsLatestState() {
        shownBatch();

        updater.update(pending(ID).settle(ApprovalStatus.EXECUTED, "done"));
        updater.update(pending(ID2).settle(ApprovalStatus.DENIED, "denied"));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications, times(2)).updateCard(eq("discord"), eq("7"), eq("m9"), card.capture(), any());
        MessageCard second = card.getAllValues().get(1);
        assertEquals(CardState.DONE, second.fields().get(0).mark().orElseThrow());
        assertEquals(CardState.DONE, second.fields().get(1).mark().orElseThrow());
        assertEquals(CardState.NEEDS_YOU, second.fields().get(2).mark().orElseThrow());
        assertEquals(2, second.actions().size(), "the third item still waits, so its buttons stay");
    }

    @Test
    void whenTheLastItemIsDecidedTheButtonsGoAndFurtherChangesEditNothing() {
        shownBatch();
        updater.update(pending(ID).settle(ApprovalStatus.EXECUTED, "done"));
        updater.update(pending(ID2).settle(ApprovalStatus.EXECUTED, "done"));
        updater.update(pending(ID3).settle(ApprovalStatus.EXECUTED, "done"));

        updater.update(pending(ID3).settle(ApprovalStatus.EXECUTED, "done"));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications, times(3)).updateCard(eq("discord"), eq("7"), eq("m9"), card.capture(), any());
        assertEquals(CardState.DONE, card.getAllValues().get(2).state());
        assertTrue(card.getAllValues().get(2).actions().isEmpty());
    }

    @Test
    void aChangeThatLeavesTheCardAsItWasIsNotSentAgain() {
        shownBatch();
        updater.update(pending(ID).settle(ApprovalStatus.EXECUTING, "running"));

        updater.update(pending(ID).settle(ApprovalStatus.EXECUTING, "running"));

        verify(notifications, times(1)).updateCard(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void aRunningNoticeAfterAnItemsOutcomeDoesNotTurnItBack() {
        shownBatch();
        updater.update(pending(ID).settle(ApprovalStatus.EXECUTED, "done"));

        updater.update(pending(ID).settle(ApprovalStatus.EXECUTING, "running"));

        verify(notifications, times(1)).updateCard(anyString(), anyString(), anyString(), any(), any());
    }
}
