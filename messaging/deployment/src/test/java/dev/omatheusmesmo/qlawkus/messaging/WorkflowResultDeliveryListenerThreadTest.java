package dev.omatheusmesmo.qlawkus.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import dev.omatheusmesmo.qlawkus.task.TaskAudit;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkflowResultDeliveryListenerThreadTest {

    private NotificationService notifications;
    private WorkflowResultDeliveryListener listener;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        listener = new WorkflowResultDeliveryListener();
        listener.notificationService = notifications;
        listener.audit = mock(TaskAudit.class);
        listener.deliveryTarget = mock(CompositeCardDeliveryTarget.class);
        reply("discord", "42", DeliveryStatus.SENT);
        reply("discord", "777", DeliveryStatus.SENT);
    }

    private void reply(String provider, String chat, DeliveryStatus status) {
        when(notifications.sendTracked(eq(provider), eq(chat), anyString(), any()))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(status, status == DeliveryStatus.SENT ? 1 : 0, 1,
                        status == DeliveryStatus.SENT ? null : "ForbiddenException", null)));
    }

    @Test
    void aReplyForAThreadIsSentToTheThreadAndNotTheChat() {
        listener.onWorkflowResultReady(new WorkflowResultReadyEvent("discord", "42", "777", "done"));

        verify(notifications).sendTracked("discord", "777", "done", null);
        verify(notifications, never()).sendTracked(eq("discord"), eq("42"), anyString(), any());
    }

    @Test
    void aReplyWithNoThreadIsSentToTheChatAsBefore() {
        listener.onWorkflowResultReady(new WorkflowResultReadyEvent("discord", "42", "done"));

        verify(notifications).sendTracked("discord", "42", "done", null);
    }

    @Test
    void aThreadThatCannotBeReachedGetsTheReplyInTheChatInstead() {
        reply("discord", "777", DeliveryStatus.FAILED);

        listener.onWorkflowResultReady(new WorkflowResultReadyEvent("discord", "42", "777", "done"));

        verify(notifications).sendTracked("discord", "777", "done", null);
        verify(notifications).sendTracked("discord", "42", "done", null);
    }

    @Test
    void aThreadThatTookSomePartsIsNotRepeatedInTheChat() {
        when(notifications.sendTracked(eq("discord"), eq("777"), anyString(), any()))
                .thenReturn(Uni.createFrom().item(new DeliveryReport(DeliveryStatus.PARTIAL, 1, 2, "TimeoutException",
                        null)));

        listener.onWorkflowResultReady(new WorkflowResultReadyEvent("discord", "42", "777", "done"));

        verify(notifications, never()).sendTracked(eq("discord"), eq("42"), anyString(), isNull());
    }

    @Test
    void aThreadSendThatThrowsGetsTheReplyInTheChatInstead() {
        when(notifications.sendTracked(eq("discord"), eq("777"), anyString(), any()))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("thread is gone")));

        listener.onWorkflowResultReady(new WorkflowResultReadyEvent("discord", "42", "777", "done"));

        verify(notifications).sendTracked("discord", "42", "done", null);
    }
}
