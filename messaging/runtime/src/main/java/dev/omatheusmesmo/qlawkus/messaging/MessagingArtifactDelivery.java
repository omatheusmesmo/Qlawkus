package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.artifact.ArtifactDelivery;
import dev.omatheusmesmo.qlawkus.artifact.ArtifactLibrary;
import io.smallrye.mutiny.Uni;

@ApplicationScoped
class MessagingArtifactDelivery implements ArtifactDelivery {

    private final ProviderRegistry providers;

    MessagingArtifactDelivery(ProviderRegistry providers) {
        this.providers = providers;
    }

    @Override
    public Uni<Void> send(String providerId, String chatId, ArtifactLibrary.Content content) {
        return send(providerId, chatId, null, content);
    }

    @Override
    public Uni<Void> send(String providerId, String chatId, String threadId, ArtifactLibrary.Content content) {
        return providers.getProvider(providerId)
                .map(provider -> provider.sendFile(chatId, Optional.ofNullable(threadId), content.handle().name(),
                        content.handle().mediaType(), content.bytes()))
                .orElseGet(() -> Uni.createFrom().failure(new IllegalStateException("Messaging provider is unavailable")));
    }
}
