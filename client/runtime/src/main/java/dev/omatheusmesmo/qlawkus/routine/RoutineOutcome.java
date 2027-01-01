package dev.omatheusmesmo.qlawkus.routine;

/** What a routine run did, for the log, the admin API and the tests. */
public enum RoutineOutcome {
    DISABLED,
    PAUSED,
    NO_DESTINATION,
    SENT,
    NO_REPORT,
    FAILED
}
