package dev.omatheusmesmo.qlawkus.messaging;

import java.time.Duration;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveOutbox;
import dev.omatheusmesmo.qlawkus.task.OwnerNoticeDelivery;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;

@ApplicationScoped
class OwnerNoticeSender implements OwnerNoticeDelivery {

    private final ProviderRegistry providers;
    private final ProactiveOutbox outbox;

    @Inject
    OwnerNoticeSender(ProviderRegistry providers, ProactiveOutbox outbox) {
        this.providers = providers;
        this.outbox = outbox;
    }

    @Override
    public boolean isAvailable(String provider) {
        return providers.isAvailable(provider);
    }

    @Override
    public void send(MessageOrigin origin, TaskDestination destination, MessageCard notice, Duration remaining) {
        MessagingProvider provider = providers.getProvider(destination.providerId()).orElseThrow();
        boolean held = outbox.holds(
                ProactiveMessage.card(origin, destination.providerId(), destination.chatId(), notice), () -> {
                });
        if (!held) {
            provider.sendCard(destination.chatId(), notice).await().atMost(remaining);
        }
    }
}
