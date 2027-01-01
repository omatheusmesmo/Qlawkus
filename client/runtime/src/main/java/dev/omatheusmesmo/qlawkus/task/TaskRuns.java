package dev.omatheusmesmo.qlawkus.task;

import java.time.LocalDate;

/**
 * What the limits of a recurring task count: the runs started on {@code day}, and the failed runs in a row, which outlive
 * the day. In a one-time task a started run says that it must not start again.
 */
public record TaskRuns(LocalDate day, int started, int failures) {

    public static final TaskRuns NONE = new TaskRuns(null, 0, 0);

    int startedOn(LocalDate today) {
        return today.equals(day) ? started : 0;
    }

    TaskRuns start(LocalDate today) {
        return new TaskRuns(today, startedOn(today) + 1, failures);
    }

    TaskRuns withFailures(int next) {
        return new TaskRuns(day, started, next);
    }
}
