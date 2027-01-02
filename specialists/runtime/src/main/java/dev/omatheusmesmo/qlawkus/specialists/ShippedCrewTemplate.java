package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

/**
 * A crew template shipped in {@code META-INF/qlawkus/crew-templates/<id>.yml}. Shipped templates are always confirmed,
 * read only, and never unattended.
 */
public record ShippedCrewTemplate(
        String id,
        String title,
        List<String> placeholders,
        List<ShippedCrewTemplateTask> tasks) {

    public ShippedCrewTemplate {
        placeholders = placeholders == null ? List.of() : List.copyOf(placeholders);
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
    }

    CrewTemplate toCrewTemplate() {
        List<CrewTemplateTask> mapped = tasks.stream().map(ShippedCrewTemplateTask::toTemplateTask).toList();
        return new CrewTemplate(id, title, mapped, placeholders, true, false, null, null, null);
    }
}
