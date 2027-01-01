package dev.omatheusmesmo.qlawkus.task;

/**
 * Where a stored task stands. {@code MISSED} is a one-time task whose time passed while the agent was
 * down or paused, so it was never run, or one that a restart cut ({@link ScheduledTask#interrupted()}); {@code INVALID} is a
 * schedule the scheduler cannot run. Both stay stored
 * and listed until the owner cancels them, and neither is registered again. {@code PAUSED} is a recurring task that failed
 * too many times in a row: it waits for the owner to resume or cancel it.
 */
public enum TaskStatus {
    ACTIVE,
    MISSED,
    INVALID,
    PAUSED
}
