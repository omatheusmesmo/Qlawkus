package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;

/** How many skills the agent may still distill today, on the owner's calendar. Kept in memory, so a restart starts over. */
@ApplicationScoped
public class ExtractionBudget {

    private record Day(LocalDate date, int created) {
    }

    private final int maxPerDay;
    private final Clock clock;
    private final AtomicReference<Day> today = new AtomicReference<>(new Day(LocalDate.EPOCH, 0));

    @Inject
    public ExtractionBudget(SkillsConfig skills, AgentConfig agent) {
        this(skills.extractor().maxNewPerDay(), Clock.system(ZoneId.of(agent.timezone())));
    }

    ExtractionBudget(int maxPerDay, Clock clock) {
        this.maxPerDay = maxPerDay;
        this.clock = clock;
    }

    boolean isSpent() {
        return current(today.get()).created() >= maxPerDay;
    }

    void spend() {
        today.updateAndGet(day -> {
            Day current = current(day);
            return new Day(current.date(), current.created() + 1);
        });
    }

    private Day current(Day day) {
        LocalDate date = LocalDate.now(clock);
        return day.date().equals(date) ? day : new Day(date, 0);
    }
}
