package dev.omatheusmesmo.qlawkus.heartbeat;

import java.time.Instant;

/**
 * Wakes the heartbeat at its next due time, so that nothing asks in between whether it is due.
 */
public interface HeartbeatAlarm {

    /**
     * Replaces the current wake-up. From {@code due} on the beat is repeated until the next call, because
     * a beat that is still held by a running turn has to be offered again.
     *
     * @param due the next due time, or {@code null} to cancel the wake-up
     * @param beat what to run
     */
    void wakeAt(Instant due, Runnable beat);
}
