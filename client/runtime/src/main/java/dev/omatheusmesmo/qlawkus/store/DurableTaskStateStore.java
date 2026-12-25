package dev.omatheusmesmo.qlawkus.store;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;

/**
 * Where the durable part of a task ledger is kept, keyed by the session id it belongs to. It is separate from the
 * {@link SessionStore} record on purpose: the ledger is written by tool events during a turn, the session record by
 * the lifecycle, and each writer must not overwrite the other's copy.
 */
public interface DurableTaskStateStore {

    /** The state saved for {@code sessionId}, or empty when none is saved or the id cannot be stored. */
    Optional<DurableTaskState> find(String sessionId);

    /**
     * Saves the state merged with the copy already saved, see {@link DurableTaskState#mergedWith}: created items of
     * both copies are kept, and the newer verification and checkpoint win.
     *
     * @throws IllegalArgumentException when the id cannot be stored by the backend
     */
    void save(String sessionId, DurableTaskState state);

    /** Drops the state saved for {@code sessionId}, if any. */
    void forget(String sessionId);

    /** Checks whether the backend can save states without saving one. */
    void verifyWritable();
}
