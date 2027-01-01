package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import dev.omatheusmesmo.qlawkus.messaging.outbox.Outboxes;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveDelivery;
import dev.omatheusmesmo.qlawkus.task.ScheduledTaskFailedEvent;
import dev.omatheusmesmo.qlawkus.task.TaskAudit;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.smallrye.mutiny.Uni;

class WorkflowResultDeliveryListenerCardTest {

    private static final TaskDestination DESTINATION = new TaskDestination("telegram", "42");

    private NotificationService notifications;
    private WorkflowResultDeliveryListener listener;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        CompositeCardDeliveryTarget deliveryTarget = mock(CompositeCardDeliveryTarget.class);
        when(deliveryTarget.targetChatId(anyString(), anyString(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1));
        listener = new WorkflowResultDeliveryListener(
                Outboxes.open(new ProactiveDelivery(notifications, mock(TaskAudit.class), deliveryTarget)));
        when(notifications.sendCardTracked(anyString(), anyString(), any(), any()))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(DeliveryStatus.SENT, 1, 1, null, null)));
    }

    @Test
    void recoveryWaitsForTheDiscordGatewayBeforeSendingTheCard() {
        MessageCard crew = MessageCard.builder(CardKind.CREW, CardState.FAILED, "Crew interrupted").build();

        Runnable delivered = mock(Runnable.class);
        listener.onCardReady(new MessageCardReadyEvent(MessageOrigin.CREW, "discord", "42", crew, delivered));

        var calls = inOrder(notifications, delivered);
        calls.verify(notifications).awaitReady("discord");
        calls.verify(notifications).sendCardTracked("discord", "42", crew, null);
        calls.verify(delivered).run();
    }

    @Test
    void aFailedCardDoesNotAcknowledgeDelivery() {
        Runnable delivered = mock(Runnable.class);
        MessageCard crew = MessageCard.builder(CardKind.CREW, CardState.FAILED, "Crew interrupted").build();
        when(notifications.sendCardTracked("discord", "42", crew, null))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(DeliveryStatus.FAILED, 0, 1, null, null)));

        listener.onCardReady(new MessageCardReadyEvent(MessageOrigin.CREW, "discord", "42", crew, delivered));

        verifyNoInteractions(delivered);
    }

    @Test
    void aCrewCompletionEventIsDeliveredAsItsCardToTheCrewsChat() {
        MessageCard crew = MessageCard.builder(CardKind.CREW, CardState.DONE, "Crew finished")
                .line(new OwnedText("release check"))
                .build();

        listener.onCardReady(new MessageCardReadyEvent(MessageOrigin.CREW, "telegram", "42", crew));

        verify(notifications).sendCardTracked("telegram", "42", crew, null);
    }

    @Test
    void aFailedScheduledTaskIsNoticedAsATaskFailureCardAtItsDestination() {
        listener.onScheduledTaskFailed(new ScheduledTaskFailedEvent("daily-report", UUID.randomUUID(), DESTINATION,
                "TimeoutException", 0));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications).sendCardTracked(eq("telegram"), eq("42"), card.capture(), isNull());
        assertEquals(CardKind.TASK_FAILURE, card.getValue().kind());
        assertEquals(CardState.FAILED, card.getValue().state());
        assertEquals("Scheduled task failed", card.getValue().title());
        assertEquals("Task daily-report failed while running.", card.getValue().lines().get(0).value());
    }

    @Test
    void theNoticeOfAPausedTaskSaysWhyAndHowToResumeIt() {
        listener.onScheduledTaskFailed(new ScheduledTaskFailedEvent("daily-report", UUID.randomUUID(), DESTINATION,
                "TimeoutException", 3));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications).sendCardTracked(eq("telegram"), eq("42"), card.capture(), isNull());
        assertEquals("Task daily-report is paused after 3 failed runs in a row (TimeoutException). "
                + "Resume it on the Schedule page of the console.", card.getValue().lines().get(0).value());
    }

    @Test
    void theNoticeOfAnInterruptedTaskSaysThatItMayHavePartlyRun() {
        listener.onScheduledTaskFailed(new ScheduledTaskFailedEvent("daily-report", UUID.randomUUID(), DESTINATION,
                "Interrupted", 0));

        ArgumentCaptor<MessageCard> card = ArgumentCaptor.forClass(MessageCard.class);
        verify(notifications).sendCardTracked(eq("telegram"), eq("42"), card.capture(), isNull());
        assertEquals("Task daily-report was running when the agent stopped, so it may have partly run. It is not run again.",
                card.getValue().lines().get(0).value());
    }
}
