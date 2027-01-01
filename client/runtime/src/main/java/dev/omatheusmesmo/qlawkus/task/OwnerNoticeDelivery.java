package dev.omatheusmesmo.qlawkus.task;

import java.time.Duration;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

/** Delivery of a bounded system card to a previously validated owner destination. */
public interface OwnerNoticeDelivery {

    boolean isAvailable(String provider);

    /**
     * Sends the card, or keeps it for later when its origin has to wait now. It throws when the card was neither sent nor
     * kept.
     */
    void send(MessageOrigin origin, TaskDestination destination, MessageCard notice, Duration remaining);
}
