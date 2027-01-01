package dev.omatheusmesmo.qlawkus.task;

/** Outcome of a manual run of a scheduled task. */
public record TaskRunResult(Outcome outcome, String detail) {

    public enum Outcome {
        NOT_FOUND,
        MISSED,
        INVALID,
        ALREADY_RUNNING,
        QUEUED,
        KEPT,
        NO_REPLY,
        SKIPPED,
        SPEND_LIMIT,
        FAILED
    }

    public static TaskRunResult of(Outcome outcome) {
        return new TaskRunResult(outcome, null);
    }

    public static TaskRunResult of(Outcome outcome, String detail) {
        return new TaskRunResult(outcome, detail);
    }
}
