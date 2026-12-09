package dev.omatheusmesmo.qlawkus.session;

/** Where a session is in its life. */
public enum SessionStatus {
    /** Taking turns. */
    ACTIVE,
    /** Set aside with a summary, to be resumed later. */
    SUSPENDED,
    /** Finished for good; its transcript is kept for the journal only. */
    CLOSED
}
