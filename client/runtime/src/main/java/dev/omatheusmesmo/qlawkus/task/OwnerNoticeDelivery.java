package dev.omatheusmesmo.qlawkus.task;

import java.time.Duration;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/** Delivery of a bounded system card to a previously validated owner destination. */
public interface OwnerNoticeDelivery {

    boolean isAvailable(String provider);

    void send(TaskDestination destination, MessageCard notice, Duration remaining);
}
