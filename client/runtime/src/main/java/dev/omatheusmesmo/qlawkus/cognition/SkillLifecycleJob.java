package dev.omatheusmesmo.qlawkus.cognition;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

/**
 * Ages skills out of the injected index by recency of use: unused skills become stale, then
 * archived (excluded from the prompt but still loadable). Using a skill revives it. Keeps the
 * injected index compact as the library grows. A proposal nobody took up is deleted. Config-gated; also triggerable via
 * {@code POST /api/admin/skills/lifecycle}.
 */
@ApplicationScoped
public class SkillLifecycleJob {
    private final AgentMeters meters;
    private final SkillStore skillStore;
    private final SkillsConfig config;
    private final ActivityLog activityLog;

    @Inject
    public SkillLifecycleJob(AgentMeters meters, SkillStore skillStore, SkillsConfig config, ActivityLog activityLog) {
        this.meters = meters;
        this.skillStore = skillStore;
        this.config = config;
        this.activityLog = activityLog;
    }

    @Scheduled(identity = "skill-lifecycle", concurrentExecution = ConcurrentExecution.SKIP, cron = "{qlawkus.skills.lifecycle.cron:0 40 3 * * ?}")
    void sweep() {
        if (config.lifecycle().enabled()) {
            WorkloadContext.runAs(WorkloadContext.BATCH,
                    () -> meters.timeJob("skill-lifecycle", this::sweepNow));
        }
    }

    /** What one sweep did: the skills whose state changed, and the proposals it deleted. */
    public record Swept(int transitioned, int expired) {
    }

    public Swept sweepNow() {
        long startedNanos = System.nanoTime();
        JobLog.Run run = JobLog.start("skill-lifecycle");
        String outcome = "failed";
        try {
            Swept swept = new Swept(
                    skillStore.sweepLifecycle(config.lifecycle().staleAfterDays(), config.lifecycle().archiveAfterDays()),
                    skillStore.expireProposals(config.proposals().expireAfterDays()));
            run.count("transitioned", swept.transitioned());
            run.count("expired", swept.expired());
            run.finish();
            outcome = "ok";
            return swept;
        } catch (RuntimeException e) {
            run.fail(e);
            throw e;
        } finally {
            ActivityRecorder.recordJob(activityLog, "skill-lifecycle", outcome, startedNanos);
        }
    }
}
