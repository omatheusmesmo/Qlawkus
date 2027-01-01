package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One fixed worker definition inside a {@link CrewTemplate}. Access ceilings, allowed tool lists, and model
 * tiers are fixed when the owner saves or confirms the template and cannot be widened when running it.
 */
@RegisterForReflection
public record CrewTemplateTask(
        String name,
        String brief,
        CrewAccess access,
        List<String> tools,
        SpecialistsConfig.Tier model,
        List<String> after,
        boolean requiresSuccess,
        String worktree,
        String specialist) {

    public CrewTemplateTask {
        access = access == null ? CrewAccess.READ : access;
        tools = tools == null ? List.of() : List.copyOf(tools);
        model = model == null ? SpecialistsConfig.Tier.DEFAULT : model;
        after = after == null ? List.of() : List.copyOf(after);
        worktree = worktree == null || worktree.isBlank() ? null : worktree.strip();
        specialist = specialist == null || specialist.isBlank() ? null : specialist.strip();
    }

    public CrewTemplateTask(String name, String brief, CrewAccess access, List<String> tools,
            SpecialistsConfig.Tier model, List<String> after, boolean requiresSuccess, String worktree) {
        this(name, brief, access, tools, model, after, requiresSuccess, worktree, null);
    }

    public CrewTemplateTask(String name, String brief, CrewAccess access, List<String> tools,
            SpecialistsConfig.Tier model, List<String> after, boolean requiresSuccess) {
        this(name, brief, access, tools, model, after, requiresSuccess, null, null);
    }

    CrewTask toCrewTask() {
        return new CrewTask(name, brief, access.word(), tools, model.word(), after, requiresSuccess, null, worktree,
                specialist);
    }
}
