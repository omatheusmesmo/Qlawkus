package dev.omatheusmesmo.qlawkus.specialists;

/** Where one worker of a crew stands. Every state after {@code RUNNING} is final. */
public enum WorkerState {
    QUEUED, RUNNING, DONE, FAILED, TIMEOUT, CANCELLED;

    boolean isFinished() {
        return this != QUEUED && this != RUNNING;
    }
}
