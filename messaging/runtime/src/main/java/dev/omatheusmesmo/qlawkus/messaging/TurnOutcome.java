package dev.omatheusmesmo.qlawkus.messaging;

/**
 * How an owner's message ended, so an adapter can leave a final mark on it.
 */
public enum TurnOutcome {

    /** A reply was sent: the agent's answer, or a command answered before the model. */
    ANSWERED,

    /** Processing failed or the platform did not accept the full reply. */
    FAILED,

    /** The sender is not on the allowlist, so nothing was sent. */
    IGNORED
}
