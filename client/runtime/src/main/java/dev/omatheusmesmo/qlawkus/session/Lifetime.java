package dev.omatheusmesmo.qlawkus.session;

/** Whether a session outlives its own inactivity. */
public enum Lifetime {
    /** Dropped after {@link Session#ttl()} without activity. */
    EPHEMERAL,
    /** Kept until the owner closes it. */
    PERSISTENT
}
