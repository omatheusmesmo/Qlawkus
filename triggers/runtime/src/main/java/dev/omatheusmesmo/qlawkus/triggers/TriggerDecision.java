package dev.omatheusmesmo.qlawkus.triggers;

/** What the endpoint answers before a turn starts. */
public enum TriggerDecision {
    ACCEPTED,
    IGNORED,
    UNAUTHORIZED,
    PAUSED,
    TOO_LARGE,
    RATE_LIMITED,
    NO_DESTINATION
}
