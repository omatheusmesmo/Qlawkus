package dev.omatheusmesmo.qlawkus.dto;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.plan.PendingPlan;
import dev.omatheusmesmo.qlawkus.plan.PlanMode;

public record PlanView(String conversation, boolean enabled, boolean expired, int stepCount, Instant expiresAt,
        String version, String text, List<PlanStepView> steps) {

    public static PlanView of(String conversation, PlanMode mode) {
        boolean enabled = mode.isEnabled(conversation);
        Optional<PendingPlan> waiting = mode.pending(conversation);
        if (waiting.isEmpty()) {
            return new PlanView(conversation, enabled, mode.hasExpiredPlan(conversation), 0, null, null, null, List.of());
        }
        PendingPlan plan = waiting.get();
        List<PlanStepView> steps = plan.steps().stream().map(PlanStepView::of).toList();
        return new PlanView(conversation, enabled, false, steps.size(), plan.expiresAt(), plan.version(),
                mode.render(plan), steps);
    }
}
