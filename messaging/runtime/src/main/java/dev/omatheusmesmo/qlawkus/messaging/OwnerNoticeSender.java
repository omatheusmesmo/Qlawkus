package dev.omatheusmesmo.qlawkus.messaging;

import java.time.Duration;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.task.OwnerNoticeDelivery;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;

@ApplicationScoped
class OwnerNoticeSender implements OwnerNoticeDelivery {

    private final ProviderRegistry providers;

    @Inject
    OwnerNoticeSender(ProviderRegistry providers) {
        this.providers = providers;
    }

    @Override
    public boolean isAvailable(String provider) {
        return providers.isAvailable(provider);
    }

    @Override
    public void send(TaskDestination destination, MessageCard notice, Duration remaining) {
        MessagingProvider provider = providers.getProvider(destination.providerId()).orElseThrow();
        provider.sendCard(destination.chatId(), notice).await().atMost(remaining);
    }
}
