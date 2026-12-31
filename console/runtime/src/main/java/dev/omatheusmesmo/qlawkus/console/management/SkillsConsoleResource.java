package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;
import java.util.List;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.cognition.SkillLimit;
import dev.omatheusmesmo.qlawkus.cognition.SkillMerges;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * The skills management page. Lists the agent's skills from the client-side {@link SkillStore}, each with the
 * source it was installed from when one is recorded, and first the proposals that wait for the owner; the per-skill
 * (accept, pin, restore, delete) and maintenance (curate, lifecycle) actions are driven from the page by HTMX against the
 * existing {@code /api/admin/skills} endpoints.
 */
@Path("/console/skills")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class SkillsConsoleResource {

    private final Template skills;
    private final SkillStore skillStore;
    private final SkillLimit limit;
    private final SkillMerges merges;
    private final SkillsConfig config;
    private final ZoneId zone;

    public SkillsConsoleResource(@Location("console/skills.html") Template skills, SkillStore skillStore,
            SkillLimit limit, SkillMerges merges, SkillsConfig config, AgentConfig agent) {
        this.skills = skills;
        this.skillStore = skillStore;
        this.limit = limit;
        this.merges = merges;
        this.config = config;
        this.zone = ZoneId.of(agent.timezone());
    }

    @GET
    public TemplateInstance page() {
        List<SkillInfo> known = skillStore.inventory();
        List<SkillRow> rows = known.stream().filter(skill -> skill.state() != SkillState.PROPOSED).map(this::row).toList();
        List<ProposedSkillRow> proposals = known.stream().filter(skill -> skill.state() == SkillState.PROPOSED)
                .map(skill -> new ProposedSkillRow(row(skill), skillStore.get(skill.name()).map(Skill::body).orElse(""),
                        merges.replacedBy(skill.name())))
                .toList();
        return skills
                .data("active", "skills")
                .data("skills", rows)
                .data("proposals", proposals)
                .data("learned", proposals.stream().filter(proposal -> !proposal.fromOutside()).toList())
                .data("brought", proposals.stream().filter(ProposedSkillRow::fromOutside).toList())
                .data("proposalDays", config.proposals().expireAfterDays())
                .data("limitReached", limit.isReached())
                .data("maxTotal", config.maxTotal())
                .data("skillCount", known.stream().filter(skill -> skill.state().isInjected()).count())
                .data("installedCount", rows.stream().filter(row -> row.source() != null).count());
    }

    private SkillRow row(SkillInfo skill) {
        String source = skillStore.originOf(skill.name()).map(SkillOrigin::source).orElse(null);
        return SkillRow.of(skill, source, merges.replacementOf(skill.name()).orElse(null), zone);
    }
}
