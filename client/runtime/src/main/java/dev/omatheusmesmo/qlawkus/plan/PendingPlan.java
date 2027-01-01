package dev.omatheusmesmo.qlawkus.plan;

import java.time.Instant;
import java.util.List;

/** An unexecuted list of recorded steps waiting for the owner to approve or discard it. */
public record PendingPlan(List<PlanStep> steps, Instant createdAt, Instant expiresAt) {

    public PendingPlan {
        steps = List.copyOf(steps);
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    /** What the owner has to have seen to approve this plan: it changes with every step that is added. */
    public String version() {
        return createdAt.toEpochMilli() + "-" + steps.size();
    }

    public boolean hasDependentSteps() {
        return steps.stream().anyMatch(PlanStep::mayDiffer);
    }
}
