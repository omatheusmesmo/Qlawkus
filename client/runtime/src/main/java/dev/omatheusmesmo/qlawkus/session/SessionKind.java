package dev.omatheusmesmo.qlawkus.session;

/** What a conversation is for, which decides how it is shown, kept and closed. */
public enum SessionKind {
    /** The owner's standing conversation, shared by every channel. */
    MAIN,
    /** A conversation the owner opened for one piece of work, with its own transcript. */
    TASK,
    /** A crew worker's conversation, owned by the crew that runs it. */
    CREW,
    /** An unattended internal conversation such as the heartbeat. */
    SYSTEM
}
