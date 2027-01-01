package dev.omatheusmesmo.qlawkus.messaging.outbox;

import java.time.Instant;

/** A message that waits. The id sorts by the time it was held and is the name of its file. */
record HeldMessage(String id, Instant heldAt, HoldReason reason, ProactiveMessage message) {
}
