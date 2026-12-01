package dev.omatheusmesmo.qlawkus.messaging.approval;

import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

/**
 * Delivers an approval prompt to the chat the request came from, as its approval card. The platform draws the
 * buttons where it has them and sends the card's text otherwise, so a request is never left without a way to
 * decide.
 */
@ApplicationScoped
public class ApprovalPromptDeliveryListener {

    private final NotificationService notifications;

    @Inject
    public ApprovalPromptDeliveryListener(NotificationService notifications) {
        this.notifications = notifications;
    }

    void onPrompt(@ObservesAsync ApprovalPromptEvent event) {
        deliver(event);
    }

    void deliver(ApprovalPromptEvent event) {
        notifications.sendCardTracked(event.providerId(), event.chatId(), event.card(), null).await().indefinitely();
    }
}
