package dev.omatheusmesmo.qlawkus.messaging;

/**
 * How an owner's message ended, so an adapter can leave a final mark on it. A turn whose reply could not be
 * delivered has no outcome: its {@code Uni} fails instead.
 */
public enum TurnOutcome {

    /** A reply was sent: the agent's answer, or a command answered before the model. */
    ANSWERED,

    /** The agent failed; the owner was sent the failure notice instead of an answer. */
    FAILED,

    /** The sender is not on the allowlist, so nothing was sent. */
    IGNORED
}
