package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * A crew template as served by the admin API, distinguishing shipped read-only templates from owner templates.
 */
@RegisterForReflection
@JsonInclude(JsonInclude.Include.NON_NULL)
record CrewTemplateView(
        String id,
        String title,
        List<CrewTemplateTask> tasks,
        List<String> placeholders,
        boolean confirmed,
        boolean unattended,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt,
        Origin origin) {

    @RegisterForReflection
    enum Origin {
        SHIPPED,
        OWNER
    }

    static CrewTemplateView of(CrewTemplate template, Origin origin) {
        return new CrewTemplateView(template.id(), template.title(), template.tasks(), template.placeholders(),
                template.confirmed(), template.unattended(), template.createdAt(), template.updatedAt(),
                template.confirmedAt(), origin);
    }
}
