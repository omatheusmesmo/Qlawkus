package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The checks of a pull request as GitHub reported them, or the reason they could not be read. The names were written by
 * whoever wrote the workflow.
 */
record PullRequestChecks(State state, List<Check> checks, String problem) {

    enum State {
        NONE,
        PENDING,
        FAILING,
        PASSING,
        UNKNOWN
    }

    record Check(String name, String state, String bucket) {

        boolean failing() {
            return FAIL.contains(bucket.toLowerCase(Locale.ROOT));
        }

        boolean pending() {
            return "pending".equalsIgnoreCase(bucket);
        }
    }

    private static final Set<String> FAIL = Set.of("fail", "cancel");

    static PullRequestChecks of(List<Check> checks) {
        return new PullRequestChecks(stateOf(checks), List.copyOf(checks), "");
    }

    static PullRequestChecks unreadable(String problem) {
        return new PullRequestChecks(State.UNKNOWN, List.of(), problem);
    }

    boolean readable() {
        return problem.isEmpty();
    }

    boolean anyPending() {
        return checks.stream().anyMatch(Check::pending);
    }

    List<Check> failing() {
        return checks.stream().filter(Check::failing).toList();
    }

    private static State stateOf(List<Check> checks) {
        if (checks.isEmpty()) {
            return State.NONE;
        }
        if (checks.stream().anyMatch(Check::failing)) {
            return State.FAILING;
        }
        return checks.stream().anyMatch(Check::pending) ? State.PENDING : State.PASSING;
    }
}
