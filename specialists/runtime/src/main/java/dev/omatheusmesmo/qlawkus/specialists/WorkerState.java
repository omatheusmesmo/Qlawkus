package dev.omatheusmesmo.qlawkus.specialists;

/**
 * Where one worker of a crew stands. Every state after {@code RUNNING} is final. {@code INTERRUPTED} is a worker
 * a restart found running: it may have partly run, so it is never run again.
 */
public enum WorkerState {
    QUEUED,
    RUNNING,
    DONE,
    FAILED,
    TIMEOUT,
    CANCELLED,
    INTERRUPTED;

    boolean isFinished() {
        return this != QUEUED && this != RUNNING;
    }
}
