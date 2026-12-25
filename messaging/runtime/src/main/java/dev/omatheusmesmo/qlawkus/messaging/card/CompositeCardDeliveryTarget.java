package dev.omatheusmesmo.qlawkus.messaging.card;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Asks every {@link CardDeliveryTarget} bean on the classpath and returns the first id that differs from the
 * event's chat id, otherwise the original chat id.
 */
@ApplicationScoped
public class CompositeCardDeliveryTarget implements CardDeliveryTarget {

    private final Instance<CardDeliveryTarget> delegates;

    @Inject
    CompositeCardDeliveryTarget(@Any Instance<CardDeliveryTarget> delegates) {
        this.delegates = delegates;
    }

    @Override
    public String targetChatId(String providerId, String chatId, MessageCard card) {
        for (CardDeliveryTarget delegate : delegates) {
            if (delegate instanceof CompositeCardDeliveryTarget) {
                continue;
            }
            String resolved = delegate.targetChatId(providerId, chatId, card);
            if (!resolved.equals(chatId)) {
                return resolved;
            }
        }
        return chatId;
    }

    @Override
    public Optional<String> crewChatId(String providerId, String crewId) {
        for (CardDeliveryTarget delegate : delegates) {
            if (delegate instanceof CompositeCardDeliveryTarget) {
                continue;
            }
            Optional<String> resolved = delegate.crewChatId(providerId, crewId);
            if (resolved.isPresent()) {
                return resolved;
            }
        }
        return Optional.empty();
    }
}
