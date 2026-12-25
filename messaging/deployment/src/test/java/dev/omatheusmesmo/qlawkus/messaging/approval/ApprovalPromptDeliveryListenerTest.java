package dev.omatheusmesmo.qlawkus.messaging.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.approval.ApprovalBatchPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import io.smallrye.mutiny.Uni;

class ApprovalPromptDeliveryListenerTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final MessageCard CARD = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU,
            "Approval needed").line(new OwnedText("Run the build.")).build();
    private static final ApprovalPromptEvent EVENT = new ApprovalPromptEvent("telegram", "42", ID, CARD);

    private NotificationService notifications;
    private ApprovalCardUpdater updater;
    private ApprovalPromptDeliveryListener listener;
    private CompositeCardDeliveryTarget targets;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        when(notifications.sendCardTracked(anyString(), anyString(), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null, Optional.of("m1"))));
        updater = mock(ApprovalCardUpdater.class);
        targets = mock(CompositeCardDeliveryTarget.class);
        when(targets.crewChatId(anyString(), anyString())).thenReturn(Optional.empty());
        listener = new ApprovalPromptDeliveryListener(notifications, updater, targets);
    }

    @Test
    void thePromptIsDeliveredAsItsApprovalCardToTheChatTheRequestCameFrom() {
        listener.deliver(EVENT);

        verify(notifications).sendCardTracked(eq("telegram"), eq("42"), eq(CARD), isNull());
    }

    @Test
    void theCardsMessageIsRememberedSoTheDecisionCanEditIt() {
        listener.deliver(EVENT);

        verify(updater).shown(EVENT, "m1");
    }

    @Test
    void aCrewWorkersPromptGoesWhereItsCrewLivesAndIsEditedThere() {
        when(targets.crewChatId("discord", "4f2c9a1e0b7d4c3e")).thenReturn(Optional.of("777"));
        ApprovalPromptEvent workers = new ApprovalPromptEvent("discord", "42", ID, CARD,
                Optional.of("4f2c9a1e0b7d4c3e"));

        listener.deliver(workers);

        verify(notifications).sendCardTracked(eq("discord"), eq("777"), eq(CARD), isNull());
        verify(updater).shown(new ApprovalPromptEvent("discord", "777", ID, CARD, Optional.of("4f2c9a1e0b7d4c3e")),
                "m1");
    }

    @Test
    void aPromptRaisedInAThreadIsDeliveredToThatThreadAndEditedThere() {
        ApprovalPromptEvent inThread = new ApprovalPromptEvent("discord", "42", ID, CARD, Optional.empty(), "777");

        listener.deliver(inThread);

        verify(notifications).sendCardTracked(eq("discord"), eq("777"), eq(CARD), isNull());
        verify(updater).shown(new ApprovalPromptEvent("discord", "777", ID, CARD, Optional.empty(), null), "m1");
    }

    @Test
    void theLanguageOfTheCardSurvivesTheMoveToItsThreadSoItsOutcomeReadsTheSame() {
        ApprovalPromptEvent inThread = new ApprovalPromptEvent("discord", "42", ID, CARD, Optional.empty(), "777",
                "pt");

        listener.deliver(inThread);

        verify(updater).shown(new ApprovalPromptEvent("discord", "777", ID, CARD, Optional.empty(), null, "pt"),
                "m1");
    }

    @Test
    void aPromptWhoseThreadCannotBeReachedFallsBackToItsChatAndIsEditedThere() {
        when(notifications.sendCardTracked(eq("discord"), eq("777"), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.FAILED, 0, 1, "ForbiddenException", 403)));
        ApprovalPromptEvent inThread = new ApprovalPromptEvent("discord", "42", ID, CARD, Optional.empty(), "777");

        listener.deliver(inThread);

        verify(notifications).sendCardTracked(eq("discord"), eq("42"), eq(CARD), isNull());
        verify(updater).shown(new ApprovalPromptEvent("discord", "42", ID, CARD, Optional.empty(), null), "m1");
    }

    @Test
    void aCrewWithNoPlaceOfItsOwnKeepsThePromptInTheChatTheCrewCameFrom() {
        ApprovalPromptEvent workers = new ApprovalPromptEvent("telegram", "42", ID, CARD,
                Optional.of("4f2c9a1e0b7d4c3e"));

        listener.deliver(workers);

        verify(notifications).sendCardTracked(eq("telegram"), eq("42"), eq(CARD), isNull());
    }

    private static final String ID2 = "fedcba9876543210fedcba9876543210";

    private static ApprovalBatchPromptEvent batch(String chatId, String threadId) {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        List<ApprovalRequest> requests = List.of(ID, ID2).stream().map(id -> new ApprovalRequest(id, "deleteEvent",
                "{}", "hash" + id, "delete", "discord:42", "discord", chatId, ApprovalStatus.PENDING, now,
                now.plusSeconds(60), null, null, null)).toList();
        return new ApprovalBatchPromptEvent("discord", chatId, requests, CARD, Optional.empty(), threadId, "pt");
    }

    @Test
    void aBatchCardIsSentOnceAndHandedToTheUpdaterWithAllItsRequests() {
        ApprovalBatchPromptEvent event = batch("42", null);

        listener.deliverBatch(event);

        verify(notifications).sendCardTracked(eq("discord"), eq("42"), eq(CARD), isNull());
        verify(updater).shownBatch(event, "m1");
    }

    @Test
    void aBatchIsRegisteredSoItsButtonsCanBeExpandedIntoOneDecisionPerRequest() {
        ApprovalBatches batches = new ApprovalBatches();
        listener = new ApprovalPromptDeliveryListener(notifications, updater, targets, batches);

        listener.deliverBatch(batch("42", null));

        assertEquals(List.of(ID, ID2), batches.members(ID));
    }

    @Test
    void aBatchRaisedInAThreadIsSentThereAndEditedThere() {
        ApprovalBatchPromptEvent event = batch("42", "777");

        listener.deliverBatch(event);

        verify(notifications).sendCardTracked(eq("discord"), eq("777"), eq(CARD), isNull());
        verify(updater).shownBatch(new ApprovalBatchPromptEvent("discord", "777", event.requests(), CARD,
                Optional.empty(), null, "pt"), "m1");
    }
}
