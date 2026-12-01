package dev.omatheusmesmo.qlawkus.task;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import java.time.Duration;

/** Delivery of a bounded system card to a previously validated owner destination. */
public interface OwnerNoticeDelivery {

    boolean isAvailable(String provider);

    void send(TaskDestination destination, MessageCard notice, Duration remaining);
}
