package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * The skills management page. Lists the agent's skills from the client-side {@link SkillStore}, each with the
 * source it was installed from when one is recorded; the per-skill (pin, delete) and maintenance (curate,
 * lifecycle) actions are driven from the page by HTMX against the existing {@code /api/admin/skills} endpoints.
 */
@Path("/console/skills")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class SkillsConsoleResource {

    private final Template skills;
    private final SkillStore skillStore;

    public SkillsConsoleResource(@Location("console/skills.html") Template skills, SkillStore skillStore) {
        this.skills = skills;
        this.skillStore = skillStore;
    }

    @GET
    public TemplateInstance page() {
        List<SkillRow> rows = skillStore.index().stream().map(this::row).toList();
        return skills
                .data("active", "skills")
                .data("skills", rows)
                .data("skillCount", rows.size())
                .data("installedCount", rows.stream().filter(row -> row.source() != null).count());
    }

    private SkillRow row(SkillSummary summary) {
        String source = skillStore.originOf(summary.name()).map(SkillOrigin::source).orElse(null);
        return new SkillRow(summary.name(), summary.description(), source);
    }
}
