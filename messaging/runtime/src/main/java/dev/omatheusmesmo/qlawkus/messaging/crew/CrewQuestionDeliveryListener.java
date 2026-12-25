package dev.omatheusmesmo.qlawkus.messaging.crew;

import java.time.Duration;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionPromptEvent;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService;
import dev.omatheusmesmo.qlawkus.messaging.card.CompositeCardDeliveryTarget;
import io.quarkus.logging.Log;

/**
 * Delivers a worker question card to the crew's chat (or companion Discord thread), records the platform message
 * identifier for reply-to routing, and registers the card with {@link CrewQuestionCardUpdater}.
 */
@ApplicationScoped
public class CrewQuestionDeliveryListener {

    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(15);

    private final NotificationService notifications;
    private final CrewQuestionCardUpdater updater;
    private final CompositeCardDeliveryTarget targets;
    private final Instance<CrewInteraction> interactions;

    @Inject
    public CrewQuestionDeliveryListener(NotificationService notifications, CrewQuestionCardUpdater updater,
            CompositeCardDeliveryTarget targets, Instance<CrewInteraction> interactions) {
        this.notifications = notifications;
        this.updater = updater;
        this.targets = targets;
        this.interactions = interactions;
    }

    void onPrompt(@ObservesAsync CrewQuestionPromptEvent event) {
        deliver(event);
    }

    void deliver(CrewQuestionPromptEvent event) {
        String targetChatId = targets.crewChatId(event.providerId(), event.crewId()).orElse(event.chatId());
        NotificationService.DeliveryReport report;
        try {
            report = notifications.sendCardTracked(event.providerId(), targetChatId, event.card(), null)
                    .await().atMost(DELIVERY_WAIT);
        } catch (RuntimeException failure) {
            Log.warnf("Crew question %s delivery failed provider=%s error=%s", event.questionId(),
                    event.providerId(), failure.getClass().getSimpleName());
            return;
        }
        report.messageRef().ifPresent(messageRef -> {
            updater.shown(event, targetChatId, messageRef);
            if (interactions != null && interactions.isResolvable()) {
                interactions.get().recordQuestionMessageRef(event.questionId(), event.providerId(), targetChatId,
                        messageRef);
            }
        });
    }
}
