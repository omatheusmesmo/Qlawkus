package dev.omatheusmesmo.qlawkus.messaging.approval;

import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

/**
 * Delivers an approval prompt to the chat the request came from, as its approval card. The platform draws the
 * buttons where it has them and sends the card's text otherwise, so a request is never left without a way to
 * decide. The card's message is handed to {@link ApprovalCardUpdater}, which edits it once the request is decided.
 */
@ApplicationScoped
public class ApprovalPromptDeliveryListener {

    private final NotificationService notifications;
    private final ApprovalCardUpdater updater;

    @Inject
    public ApprovalPromptDeliveryListener(NotificationService notifications, ApprovalCardUpdater updater) {
        this.notifications = notifications;
        this.updater = updater;
    }

    void onPrompt(@ObservesAsync ApprovalPromptEvent event) {
        deliver(event);
    }

    void deliver(ApprovalPromptEvent event) {
        NotificationService.DeliveryReport report = notifications.sendCardTracked(event.providerId(), event.chatId(),
                event.card(), null).await().indefinitely();
        report.messageRef().ifPresent(messageRef -> updater.shown(event, messageRef));
    }
}
