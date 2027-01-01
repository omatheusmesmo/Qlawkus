package dev.omatheusmesmo.qlawkus.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import dev.omatheusmesmo.qlawkus.messaging.outbox.Outboxes;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveDelivery;
import dev.omatheusmesmo.qlawkus.task.TaskAudit;
import io.smallrye.mutiny.Uni;

class WorkflowResultDeliveryListenerThreadTest {

    private NotificationService notifications;
    private WorkflowResultDeliveryListener listener;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        listener = new WorkflowResultDeliveryListener(Outboxes.open(new ProactiveDelivery(notifications,
                mock(TaskAudit.class), mock(CompositeCardDeliveryTarget.class))));
        when(notifications.sendTracked(eq("discord"), eq("42"), anyString(), any()))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(DeliveryStatus.SENT, 1, 1, null, null)));
        threadReply(DeliveryStatus.SENT);
    }

    private void threadReply(DeliveryStatus status) {
        when(notifications.sendTracked(eq("discord"), eq("42"), eq(Optional.of("777")), anyString(), any()))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(status, status == DeliveryStatus.SENT ? 1 : 0, 1,
                        status == DeliveryStatus.SENT ? null : "ForbiddenException", null)));
    }

    @Test
    void remindersKeepTheParentChatAndTheThreadForTheProvider() {
        when(notifications.sendTracked(anyString(), anyString(), any(), anyString(), any()))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(DeliveryStatus.SENT, 1, 1, null, null)));

        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "slack", "C123", "1700.0002", "done"));
        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "telegram", "101", "77", "done"));

        verify(notifications).sendTracked("slack", "C123", Optional.of("1700.0002"), "done", null);
        verify(notifications).sendTracked("telegram", "101", Optional.of("77"), "done", null);
    }

    @Test
    void aReplyForAThreadIsSentToTheThreadAndNotTheChat() {
        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "discord", "42", "777", "done"));

        verify(notifications).sendTracked("discord", "42", Optional.of("777"), "done", null);
        verify(notifications, never()).sendTracked(eq("discord"), eq("42"), anyString(), any());
    }

    @Test
    void aReplyWithNoThreadIsSentToTheChatAsBefore() {
        listener.onWorkflowResultReady(new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "discord", "42", "done"));

        verify(notifications).sendTracked("discord", "42", "done", null);
    }

    @Test
    void aThreadThatCannotBeReachedGetsTheReplyInTheChatInstead() {
        threadReply(DeliveryStatus.FAILED);

        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "discord", "42", "777", "done"));

        verify(notifications).sendTracked("discord", "42", Optional.of("777"), "done", null);
        verify(notifications).sendTracked("discord", "42", "done", null);
    }

    @Test
    void aThreadThatTookSomePartsIsNotRepeatedInTheChat() {
        when(notifications.sendTracked(eq("discord"), eq("42"), eq(Optional.of("777")), anyString(), any()))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(DeliveryStatus.PARTIAL, 1, 2, "TimeoutException",
                        null)));

        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "discord", "42", "777", "done"));

        verify(notifications, never()).sendTracked(eq("discord"), eq("42"), anyString(), isNull());
    }

    @Test
    void aThreadSendThatThrowsGetsTheReplyInTheChatInstead() {
        when(notifications.sendTracked(eq("discord"), eq("42"), eq(Optional.of("777")), anyString(), any()))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("thread is gone")));

        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "discord", "42", "777", "done"));

        verify(notifications).sendTracked("discord", "42", "done", null);
    }
}
