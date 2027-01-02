package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

/**
 * One task inside a {@link ShippedCrewTemplate}, kept as plain text, booleans and lists so Quarkus can record it into
 * bytecode.
 */
public record ShippedCrewTemplateTask(
        String name,
        String brief,
        String access,
        List<String> tools,
        String model,
        List<String> after,
        boolean requiresSuccess,
        String specialist) {

    public ShippedCrewTemplateTask {
        access = access == null ? CrewAccess.READ.word() : access;
        model = model == null ? SpecialistsConfig.Tier.DEFAULT.word() : model;
        tools = tools == null ? List.of() : List.copyOf(tools);
        after = after == null ? List.of() : List.copyOf(after);
    }

    CrewTask toCrewTask() {
        return new CrewTask(name, brief, access, tools, model, after, requiresSuccess, null, null, specialist);
    }

    CrewTemplateTask toTemplateTask() {
        return new CrewTemplateTask(name, brief, CrewAccess.parse(access), tools, SpecialistsConfig.Tier.parse(model), after,
                requiresSuccess, null, specialist);
    }
}
