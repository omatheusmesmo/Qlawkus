package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;
import java.util.Locale;

import dev.omatheusmesmo.qlawkus.plan.PlanRun;

public record PlanRunView(String status, String report, List<Step> steps) {

    public record Step(int number, String tool, String status, String detail) {
    }

    public static PlanRunView of(PlanRun.Result result) {
        List<Step> steps = result.steps().stream()
                .map(outcome -> new Step(outcome.step().number(), outcome.step().tool(),
                        outcome.status().name().toLowerCase(Locale.ROOT), outcome.detail()))
                .toList();
        return new PlanRunView(result.status().name().toLowerCase(Locale.ROOT), result.report(), steps);
    }
}
