package dev.omatheusmesmo.qlawkus.messaging;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveDelivery;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage.Text;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveOutbox;
import dev.omatheusmesmo.qlawkus.task.ScheduledTaskFailedEvent;
import io.quarkus.logging.Log;

/** Hands what the agent wants to say on its own to the {@link ProactiveOutbox}, which sends it now or later. */
@ApplicationScoped
public class WorkflowResultDeliveryListener {

    private final ProactiveOutbox outbox;

    @Inject
    public WorkflowResultDeliveryListener(ProactiveOutbox outbox) {
        this.outbox = outbox;
    }

    void onWorkflowResultReady(@ObservesAsync WorkflowResultReadyEvent event) {
        Log.infof("WorkflowResultDeliveryListener: delivering workflow result origin=%s provider=%s chatId=%s responseLen=%d",
                event.origin().label(), event.providerId(), event.chatId(), event.response().length());
        outbox.submit(new ProactiveMessage(event.origin(), event.providerId(), event.chatId(), event.threadId(),
                new Text(event.response()), event.taskId(), event.runId()));
    }

    void onCardReady(@ObservesAsync MessageCardReadyEvent event) {
        outbox.submit(ProactiveMessage.card(event.origin(), event.providerId(), event.chatId(), event.card()),
                event.onDelivered());
    }

    void onScheduledTaskFailed(@ObservesAsync ScheduledTaskFailedEvent event) {
        outbox.submit(ProactiveDelivery.failureNotice(event.taskId(), event.runId(), event.destination(), reason(event)));
    }

    private static String reason(ScheduledTaskFailedEvent event) {
        if (event.interrupted()) {
            return "was running when the agent stopped, so it may have partly run. It is not run again";
        }
        return event.pausedAfter() == 0 ? "failed while running"
                : "is paused after " + event.pausedAfter() + " failed runs in a row (" + event.errorType()
                        + "). Resume it on the Schedule page of the console";
    }
}
