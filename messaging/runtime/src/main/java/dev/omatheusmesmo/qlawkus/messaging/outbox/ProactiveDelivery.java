package dev.omatheusmesmo.qlawkus.messaging.outbox;

import java.util.Optional;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.messaging.DeliveryProblems;
import dev.omatheusmesmo.qlawkus.messaging.MessagingLog;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage.Card;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage.Text;
import dev.omatheusmesmo.qlawkus.task.TaskAudit;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.quarkus.logging.Log;

/** Sends one message and keeps its place in the history of the task behind it. It decides nothing about when. */
@ApplicationScoped
public class ProactiveDelivery {

    private final NotificationService notifications;
    private final TaskAudit audit;
    private final CompositeCardDeliveryTarget cardTarget;

    @Inject
    public ProactiveDelivery(NotificationService notifications, TaskAudit audit, CompositeCardDeliveryTarget cardTarget) {
        this.notifications = notifications;
        this.audit = audit;
        this.cardTarget = cardTarget;
    }

    /** Waits for the provider to be ready and sends. It answers with a failed report and never throws. */
    @ActivateRequestContext
    public DeliveryReport deliver(ProactiveMessage message) {
        try {
            notifications.awaitReady(message.providerId());
            return switch (message.content()) {
                case Text(String text) -> deliver(message, text);
                case Card(MessageCard card) -> deliver(message, card);
            };
        } catch (RuntimeException failure) {
            Log.warnf("A %s message could not be delivered provider=%s: %s", message.origin().label(),
                    message.providerId(), DeliveryProblems.explain(message.providerId(), failure));
            return new DeliveryReport(DeliveryStatus.FAILED, 0, 0, MessagingLog.exceptionName(failure), null);
        }
    }

    /**
     * Sends the reply to the thread it belongs in. When nothing of it reached the thread (it was deleted, locked, or
     * the bot lost access), the reply goes to the chat the thread is in and the reason is logged, so a reminder that
     * fires weeks later is not lost. A thread that took part of the reply is not repeated in the chat.
     */
    private DeliveryReport deliver(ProactiveMessage message, String text) {
        if (message.threadId() != null) {
            String errorType;
            try {
                DeliveryReport inThread = notifications.sendTracked(message.providerId(), message.chatId(),
                        Optional.of(message.threadId()), text, null).await().indefinitely();
                if (inThread.status() != DeliveryStatus.FAILED) {
                    return inThread;
                }
                errorType = inThread.errorType();
            } catch (RuntimeException failure) {
                errorType = MessagingLog.exceptionName(failure);
            }
            Log.warnf("Workflow result could not be delivered to its thread provider=%s error=%s, sending it to the chat",
                    message.providerId(), errorType);
        }
        return notifications.sendTracked(message.providerId(), message.chatId(), text, null).await().indefinitely();
    }

    private DeliveryReport deliver(ProactiveMessage message, MessageCard card) {
        String chatId = message.failureNotice() ? message.chatId()
                : cardTarget.targetChatId(message.providerId(), message.chatId(), card);
        return notifications.sendCardTracked(message.providerId(), chatId, card, null).await().indefinitely();
    }

    void record(ProactiveMessage message, DeliveryReport report) {
        record(message, stage(message, report.status()), report.errorType(), report.httpStatus(), report.acceptedParts(),
                report.totalParts());
    }

    void record(ProactiveMessage message, Stage stage, String errorType) {
        record(message, stage, errorType, null, null, null);
    }

    private void record(ProactiveMessage message, Stage stage, String errorType, Integer httpStatus,
            Integer acceptedParts, Integer totalParts) {
        if (message.runId() != null) {
            audit.record(new TaskAuditEvent(message.taskId(), message.runId(), message.providerId(), stage, null, errorType,
                    httpStatus, acceptedParts, totalParts));
        }
    }

    private static Stage stage(ProactiveMessage message, DeliveryStatus status) {
        if (message.failureNotice()) {
            return status == DeliveryStatus.SENT ? Stage.FAILURE_NOTICE_SENT : Stage.FAILURE_NOTICE_FAILED;
        }
        return switch (status) {
            case SENT -> Stage.DELIVERY_SENT;
            case PARTIAL -> Stage.DELIVERY_PARTIAL;
            case FAILED -> Stage.DELIVERY_FAILED;
            case NO_PROVIDER -> Stage.DELIVERY_NO_PROVIDER;
        };
    }

    /** The notice that a run of a task went wrong, for the chat the task reports to. */
    public static ProactiveMessage failureNotice(String taskId, UUID runId, TaskDestination destination, String reason) {
        MessageCard notice = MessageCard.builder(CardKind.TASK_FAILURE, CardState.FAILED, "Scheduled task failed")
                .line(new UntrustedText("Task " + taskId + " " + reason + "."))
                .build();
        return new ProactiveMessage(MessageOrigin.SCHEDULED_TASK, destination.providerId(), destination.chatId(), null,
                new Card(notice), taskId, runId);
    }
}
