package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;
import java.util.function.UnaryOperator;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Reads a crew template that an extension ships in {@code META-INF/qlawkus/crew-templates/<id>.yml}. The plan follows the
 * rules of every other crew. Every error is an {@link IllegalArgumentException} that names the broken rule.
 */
public final class ShippedCrewTemplateFile {

    private static final int MAX_TASKS = 8;
    private static final ObjectMapper STRICT = SpecialistFile.YAML.rebuild()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

    private ShippedCrewTemplateFile() {
    }

    public static ShippedCrewTemplate parse(String source) {
        ShippedCrewTemplate template = read(source);
        if (template == null || !SpecialistDefinition.validId(template.id())) {
            throw new IllegalArgumentException("id must match [a-z][a-z0-9-]{0,31}");
        }
        try {
            CrewTemplateService.validatePlaceholders(template.placeholders());
            CrewService.validatePlan(template.title(),
                    template.tasks().stream().map(ShippedCrewTemplateTask::toCrewTask).toList(),
                    MAX_TASKS, CrewService.MAX_DEPTH, List.of(SpecialistsConfig.Tier.DEFAULT), UnaryOperator.identity());
        } catch (SpecialistProblem broken) {
            throw new IllegalArgumentException(broken.getMessage().replaceFirst("\\.$", ""));
        }
        return template;
    }

    private static ShippedCrewTemplate read(String source) {
        try {
            return STRICT.readValue(source, ShippedCrewTemplate.class);
        } catch (UnrecognizedPropertyException unknown) {
            throw new IllegalArgumentException(unknown.getReferringClass() == ShippedCrewTemplateTask.class
                    ? "a task may only hold name, brief, access, tools, model, after, requiresSuccess and specialist,"
                            + " and never a worktree"
                    : "the template may only hold id, title, placeholders and tasks, and is never unattended");
        } catch (JacksonException malformed) {
            throw new IllegalArgumentException("the template is not valid YAML, or a value has the wrong type");
        }
    }
}
