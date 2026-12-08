package dev.omatheusmesmo.qlawkus.messaging.approval;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;

/**
 * Delivers an approval prompt to the chat the request came from, as its approval card. The platform draws the
 * buttons where it has them and sends the card's text otherwise, so a request is never left without a way to
 * decide. A crew worker's prompt goes to the chat that crew has of its own when the channel gives it one (its
 * Discord thread), so the owner decides next to that crew's work. The card's message is handed to
 * {@link ApprovalCardUpdater} with the chat it landed in, which edits it there once the request is decided.
 */
@ApplicationScoped
public class ApprovalPromptDeliveryListener {

    private final NotificationService notifications;
    private final ApprovalCardUpdater updater;
    private final CompositeCardDeliveryTarget targets;

    @Inject
    public ApprovalPromptDeliveryListener(NotificationService notifications, ApprovalCardUpdater updater,
            CompositeCardDeliveryTarget targets) {
        this.notifications = notifications;
        this.updater = updater;
        this.targets = targets;
    }

    void onPrompt(@ObservesAsync ApprovalPromptEvent event) {
        deliver(event);
    }

    void deliver(ApprovalPromptEvent event) {
        ApprovalPromptEvent placed = placed(event);
        NotificationService.DeliveryReport report = notifications.sendCardTracked(placed.providerId(),
                placed.chatId(), placed.card(), null).await().indefinitely();
        report.messageRef().ifPresent(messageRef -> updater.shown(placed, messageRef));
    }

    private ApprovalPromptEvent placed(ApprovalPromptEvent event) {
        return event.crewId()
                .flatMap(crewId -> targets.crewChatId(event.providerId(), crewId))
                .map(chatId -> new ApprovalPromptEvent(event.providerId(), chatId, event.requestId(), event.card(),
                        event.crewId()))
                .orElse(event);
    }
}
