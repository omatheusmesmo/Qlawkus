package dev.omatheusmesmo.qlawkus.crew;

import java.util.List;

/**
 * Optional SPI implemented by {@code qlawkus-specialists} to drain queued owner notes at the next tool
 * boundary of a running crew worker.
 */
public interface CrewNoteDelivery {

    /**
     * Atomically claims and marks delivered any queued owner notes waiting for the running worker identified by
     * {@code conversationId}.
     */
    List<String> drainPendingNotes(String conversationId);
}
