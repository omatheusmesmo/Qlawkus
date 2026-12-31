package dev.omatheusmesmo.qlawkus.cognition;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.config.MemoryCurationConfig;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

/**
 * Background curation of the owner profile (Hermes' self-improvement / background review). Scattered
 * facts accumulate over time and can drift or contradict; this job periodically folds them into the
 * coherent {@link UserProfile} that is injected on every turn. Facts in the vector store are left
 * untouched (still the source of truth), so the LLM pass can only improve the profile, never lose
 * data. A fact learned from outside content is left out: the profile is in every prompt, where nothing would tell it
 * from the word of the owner. Config-gated.
 */
@ApplicationScoped
public class MemoryCurationJob {

    private static final DateTimeFormatter SAVED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);

    private final AgentMeters meters;
    private final ChatModel chatModel;
    private final FactStore factStore;
    private final MemoryCurationConfig config;
    private final UserProfileStore userProfileStore;
    private final ActivityLog activityLog;

    @Inject
    public MemoryCurationJob(AgentMeters meters, ChatModel chatModel, FactStore factStore, MemoryCurationConfig config,
            UserProfileStore userProfileStore, ActivityLog activityLog) {
        this.meters = meters;
        this.chatModel = chatModel;
        this.factStore = factStore;
        this.config = config;
        this.userProfileStore = userProfileStore;
        this.activityLog = activityLog;
    }

    @Scheduled(identity = "memory-curation", concurrentExecution = ConcurrentExecution.SKIP, cron = "{qlawkus.memory-curation.cron:0 45 3 * * ?}")
    void curate() {
        if (config.enabled()) {
            WorkloadContext.runAs(WorkloadContext.BATCH,
                    () -> meters.timeJob("memory-curation", () -> curateProfile() ? 1L : 0L));
        }
    }

    public boolean curateProfile() {
        long startedNanos = System.nanoTime();
        JobLog.Run run = JobLog.start("memory-curation");
        String outcome = "failed";
        try {
            boolean refreshed = refreshProfile(run);
            run.count("refreshed", refreshed ? 1 : 0);
            run.finish();
            outcome = "ok";
            return refreshed;
        } catch (RuntimeException e) {
            run.fail(e);
            throw e;
        } finally {
            ActivityRecorder.recordJob(activityLog, "memory-curation", outcome, startedNanos);
        }
    }

    private boolean refreshProfile(JobLog.Run run) {
        List<String> facts = factStore.listFacts(config.maxFacts()).stream()
                .filter(fact -> !FactOrigin.EXTERNAL.value().equals(fact.origin()))
                .map(MemoryCurationJob::dated).toList();
        run.count("facts", facts.size());
        if (facts.isEmpty()) {
            return false;
        }

        UserProfile profile = userProfileStore.load();
        if (profile == null) {
            return false;
        }

        String prompt = """
                You maintain a concise profile of your owner (the single person this agent serves).
                Below is the current profile and the durable facts remembered about them. Produce an
                updated owner profile in markdown that:
                - merges everything into one coherent, compact profile
                - removes duplicates and resolves contradictions (prefer the most specific / most recent)
                - keeps only durable facts: name, role, location, stack, preferences, projects, conventions
                - omits ephemeral details (task progress, IDs, anything stale within a week)
                Return ONLY the profile markdown, with no preamble.

                Current profile:
                %s

                Remembered facts, each with the time it was saved (leave those times out of the profile):
                %s""".formatted(
                profile.profile == null ? "(empty)" : profile.profile,
                String.join("\n", facts));

        try {
            String updated = chatModel.chat(prompt);
            if (updated == null || updated.isBlank()) {
                return false;
            }
            profile.rewriteProfile(updated.trim());
            userProfileStore.save(profile);
            return true;
        } catch (Exception e) {
            run.fail(e);
            return false;
        }
    }

    private static String dated(FactView fact) {
        return "- [" + (fact.savedAt() == null ? "no date" : SAVED.format(fact.savedAt())) + "] " + fact.text();
    }
}
