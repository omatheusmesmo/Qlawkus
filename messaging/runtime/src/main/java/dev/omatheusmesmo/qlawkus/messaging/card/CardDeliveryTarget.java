package dev.omatheusmesmo.qlawkus.messaging.card;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Chooses which chat id receives a system card. The default sends to the id on the event; platforms may
 * override to route a crew completion card into a crew thread, for example.
 */
public interface CardDeliveryTarget {

    String targetChatId(String providerId, String chatId, MessageCard card);
}
