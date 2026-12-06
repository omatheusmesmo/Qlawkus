package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One worker on the board, with what it was granted, the model tier it runs on and the approvals decided for it.
 * A failure keeps the type of the error only, never its message, except for the tool call ceiling, whose text
 * names the setting.
 */
@RegisterForReflection
public record CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
        List<String> after, boolean requiresSuccess, WorkerState state, Instant queuedAt, Instant startedAt,
        Instant finishedAt, String result, String error, List<CrewApproval> approvals, long tokens) {

    private static final int MAX_APPROVALS = 20;

    public CrewWorker {
        after = after == null ? List.of() : List.copyOf(after);
        approvals = approvals == null ? List.of() : List.copyOf(approvals);
    }

    public CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
            List<String> after, boolean requiresSuccess, WorkerState state, Instant queuedAt, Instant startedAt,
            Instant finishedAt, String result, String error, List<CrewApproval> approvals) {
        this(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt, finishedAt, result, error,
                approvals, 0L);
    }

    public CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model, WorkerState state,
            Instant queuedAt, Instant startedAt, Instant finishedAt, String result, String error,
            List<CrewApproval> approvals) {
        this(name, brief, grant, model, List.of(), false, state, queuedAt, startedAt, finishedAt, result, error,
                approvals, 0L);
    }

    static CrewWorker queued(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model, Instant at) {
        return queued(name, brief, grant, model, List.of(), false, at);
    }

    static CrewWorker queued(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
            List<String> after, boolean requiresSuccess, Instant at) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, WorkerState.QUEUED, at, null, null,
                null, null, List.of(), 0L);
    }

    CrewWorker started(Instant at) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, WorkerState.RUNNING, queuedAt, at,
                null, null, null, approvals, tokens);
    }

    CrewWorker finished(WorkerState outcome, Instant at, String output, String errorType) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, outcome, queuedAt, startedAt, at,
                output, errorType, approvals, tokens);
    }

    CrewWorker withTokens(long updatedTokens) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, updatedTokens);
    }

    CrewWorker withApproval(CrewApproval approval) {
        List<CrewApproval> next = new ArrayList<>(approvals);
        next.removeIf(kept -> kept.id().equals(approval.id()));
        next.add(approval);
        List<CrewApproval> bounded = next.subList(Math.max(0, next.size() - MAX_APPROVALS), next.size());
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, bounded, tokens);
    }
}
