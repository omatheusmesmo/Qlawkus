package dev.omatheusmesmo.qlawkus.dto;

import dev.omatheusmesmo.qlawkus.plan.PlanStep;

public record PlanStepView(int number, String tool, String summary, boolean mayDiffer) {

    public static PlanStepView of(PlanStep step) {
        return new PlanStepView(step.number(), step.tool(), step.summary(), step.mayDiffer());
    }
}
