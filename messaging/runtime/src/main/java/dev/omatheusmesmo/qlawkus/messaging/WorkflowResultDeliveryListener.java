package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Optional;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import dev.omatheusmesmo.qlawkus.task.ScheduledTaskFailedEvent;
import dev.omatheusmesmo.qlawkus.task.TaskAudit;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.quarkus.logging.Log;

@ApplicationScoped
public class WorkflowResultDeliveryListener {

    private final NotificationService notificationService;
    private final TaskAudit audit;
    private final CompositeCardDeliveryTarget deliveryTarget;

    @Inject
    public WorkflowResultDeliveryListener(NotificationService notificationService, TaskAudit audit,
            CompositeCardDeliveryTarget deliveryTarget) {
        this.notificationService = notificationService;
        this.audit = audit;
        this.deliveryTarget = deliveryTarget;
    }

    void onWorkflowResultReady(@ObservesAsync WorkflowResultReadyEvent event) {
        Log.infof("WorkflowResultDeliveryListener: delivering workflow result provider=%s chatId=%s responseLen=%d",
                event.providerId(), event.chatId(), event.response().length());

        Stage stage;
        try {
            notificationService.awaitReady(event.providerId());
            var report = deliver(event);
            stage = switch (report.status()) {
                case SENT -> Stage.DELIVERY_SENT;
                case PARTIAL -> Stage.DELIVERY_PARTIAL;
                case FAILED -> Stage.DELIVERY_FAILED;
                case NO_PROVIDER -> Stage.DELIVERY_NO_PROVIDER;
            };
            record(event.taskId(), event.runId(), event.providerId(), stage, report);
        } catch (RuntimeException failure) {
            String errorType = MessagingLog.exceptionName(failure);
            stage = Stage.DELIVERY_FAILED;
            recordFailure(event.taskId(), event.runId(), event.providerId(), stage, errorType);
            Log.warnf("Workflow result delivery failed provider=%s: %s", event.providerId(),
                    DeliveryProblems.explain(event.providerId(), failure));
        }
        if (event.runId() != null && stage != Stage.DELIVERY_SENT && stage != Stage.DELIVERY_NO_PROVIDER) {
            sendFailureNotice(event.taskId(), event.runId(), new TaskDestination(event.providerId(), event.chatId()),
                    "ran but its full reply could not be delivered");
        }
    }

    /**
     * Sends the reply to the thread it belongs in. When nothing of it reached the thread (it was deleted, locked, or
     * the bot lost access), the reply goes to the chat the thread is in and the reason is logged, so a reminder that
     * fires weeks later is not lost. A thread that took part of the reply is not repeated in the chat.
     */
    private NotificationService.DeliveryReport deliver(WorkflowResultReadyEvent event) {
        if (event.threadId() != null) {
            String errorType;
            try {
                var inThread = notificationService.sendTracked(event.providerId(), event.chatId(),
                        Optional.of(event.threadId()), event.response(), null).await().indefinitely();
                if (inThread.status() != NotificationService.DeliveryStatus.FAILED) {
                    return inThread;
                }
                errorType = inThread.errorType();
            } catch (RuntimeException failure) {
                errorType = MessagingLog.exceptionName(failure);
            }
            Log.warnf("Workflow result could not be delivered to its thread provider=%s error=%s, sending it to the chat",
                    event.providerId(), errorType);
        }
        return notificationService.sendTracked(event.providerId(), event.chatId(), event.response(), null)
                .await().indefinitely();
    }

    void onCardReady(@ObservesAsync MessageCardReadyEvent event) {
        try {
            notificationService.awaitReady(event.providerId());
            String chatId = deliveryTarget.targetChatId(event.providerId(), event.chatId(), event.card());
            var report = notificationService.sendCardTracked(event.providerId(), chatId, event.card(), null)
                    .await().indefinitely();
            if (report.status() == NotificationService.DeliveryStatus.SENT) {
                event.onDelivered().run();
            }
        } catch (RuntimeException failure) {
            Log.warnf("System card could not be delivered provider=%s error=%s", event.providerId(),
                    MessagingLog.exceptionName(failure));
        }
    }

    void onScheduledTaskFailed(@ObservesAsync ScheduledTaskFailedEvent event) {
        sendFailureNotice(event.taskId(), event.runId(), event.destination(), reason(event));
    }

    private static String reason(ScheduledTaskFailedEvent event) {
        return event.pausedAfter() == 0 ? "failed while running"
                : "is paused after " + event.pausedAfter() + " failed runs in a row (" + event.errorType()
                        + "). Resume it on the Schedule page of the console";
    }

    private void sendFailureNotice(String taskId, UUID runId, TaskDestination destination, String reason) {
        MessageCard notice = MessageCard.builder(CardKind.TASK_FAILURE, CardState.FAILED, "Scheduled task failed")
                .line(new UntrustedText("Task " + taskId + " " + reason + "."))
                .build();
        try {
            var report = notificationService.sendCardTracked(destination.providerId(), destination.chatId(), notice, null)
                    .await().indefinitely();
            Stage stage = report.status() == NotificationService.DeliveryStatus.SENT
                    ? Stage.FAILURE_NOTICE_SENT
                    : Stage.FAILURE_NOTICE_FAILED;
            record(taskId, runId, destination.providerId(), stage, report);
        } catch (RuntimeException failure) {
            String errorType = MessagingLog.exceptionName(failure);
            recordFailure(taskId, runId, destination.providerId(), Stage.FAILURE_NOTICE_FAILED, errorType);
            Log.warnf("Scheduled task failure notice could not be sent provider=%s: %s",
                    destination.providerId(), DeliveryProblems.explain(destination.providerId(), failure));
        }
    }

    private void record(String taskId, UUID runId, String provider, Stage stage,
            NotificationService.DeliveryReport report) {
        if (runId != null) {
            audit.record(new TaskAuditEvent(taskId, runId, provider, stage, null, report.errorType(),
                    report.httpStatus(), report.acceptedParts(), report.totalParts()));
        }
    }

    private void recordFailure(String taskId, UUID runId, String provider, Stage stage, String errorType) {
        if (runId != null) {
            audit.record(new TaskAuditEvent(taskId, runId, provider, stage, null, errorType, null, null, null));
        }
    }
}
