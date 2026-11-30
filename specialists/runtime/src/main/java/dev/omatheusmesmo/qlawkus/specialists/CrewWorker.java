package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One worker on the board, with what it was granted and the approvals decided for it. A failure keeps the
 * type of the error only, never its message.
 */
@RegisterForReflection
public record CrewWorker(String name, String brief, CrewGrant grant, WorkerState state, Instant queuedAt,
        Instant startedAt, Instant finishedAt, String result, String error, List<CrewApproval> approvals) {

    private static final int MAX_APPROVALS = 20;

    public CrewWorker {
        approvals = approvals == null ? List.of() : List.copyOf(approvals);
    }

    static CrewWorker queued(String name, String brief, CrewGrant grant, Instant at) {
        return new CrewWorker(name, brief, grant, WorkerState.QUEUED, at, null, null, null, null, List.of());
    }

    CrewWorker started(Instant at) {
        return new CrewWorker(name, brief, grant, WorkerState.RUNNING, queuedAt, at, null, null, null, approvals);
    }

    CrewWorker finished(WorkerState outcome, Instant at, String output, String errorType) {
        return new CrewWorker(name, brief, grant, outcome, queuedAt, startedAt, at, output, errorType, approvals);
    }

    CrewWorker withApproval(CrewApproval approval) {
        List<CrewApproval> next = new ArrayList<>(approvals);
        next.removeIf(kept -> kept.id().equals(approval.id()));
        next.add(approval);
        List<CrewApproval> bounded = next.subList(Math.max(0, next.size() - MAX_APPROVALS), next.size());
        return new CrewWorker(name, brief, grant, state, queuedAt, startedAt, finishedAt, result, error, bounded);
    }
}
