package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;

/** Whether the agent may still learn a new skill today, on the owner's calendar: it counts the ones it has from today. */
@ApplicationScoped
public class ExtractionBudget {

    private final SkillStore skills;
    private final int maxPerDay;
    private final Clock clock;

    @Inject
    public ExtractionBudget(SkillStore skills, SkillsConfig config, AgentConfig agent) {
        this(skills, config.extractor().maxNewPerDay(), Clock.system(ZoneId.of(agent.timezone())));
    }

    ExtractionBudget(SkillStore skills, int maxPerDay, Clock clock) {
        this.skills = skills;
        this.maxPerDay = maxPerDay;
        this.clock = clock;
    }

    boolean isSpent() {
        Instant midnight = LocalDate.now(clock).atStartOfDay(clock.getZone()).toInstant();
        return skills.inventory().stream()
                .filter(skill -> skill.creator() == SkillCreator.LEARNED && skill.createdAt() != null
                        && !skill.createdAt().isBefore(midnight))
                .count() >= maxPerDay;
    }
}
