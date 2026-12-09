package dev.omatheusmesmo.qlawkus.session;

/** Which entry point a message or a turn comes from, which decides the session it falls back to. */
public enum SessionOrigin {
    /** A message from a chat adapter. */
    CHAT,
    /** The REST API. */
    REST,
    /** The console. */
    CONSOLE,
    /** The console voice session. */
    VOICE,
    /** A routine the owner scheduled. */
    ROUTINE,
    /** The heartbeat turn. */
    HEARTBEAT,
    /** The agent's reflection at startup. */
    STARTUP,
    /** A scheduled task. */
    SCHEDULE,
    /** A crew worker, which always names its session. */
    CREW
}
