package dev.omatheusmesmo.qlawkus.health;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;
import org.eclipse.microprofile.health.Readiness;

import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import dev.omatheusmesmo.qlawkus.cognition.JournalDays;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.DurableTaskStateStore;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.OwnerChatStore;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

/**
 * Reports whether the agent can run a turn, and which stores it would run one without.
 *
 * <p>
 * The agent is single-instance, so DOWN does not move traffic to another replica: it means nobody
 * answers. Only what a turn cannot do without is therefore blocking. {@code SoulEngine} reads the
 * persona, the owner profile and the skill index to build every system message, and every turn
 * appends to working memory. Writing facts, journals, skills, the persona and the profile happens in
 * tools and background jobs; when one of those cannot be written the agent still answers, it just
 * stops learning, so the check stays UP and names the store under {@code degraded}. The agent-created
 * task records and the session records (where a crew thread is bound) are such stores: when they cannot be written, a task
 * scheduled now would not survive
 * a restart, but the tasks already registered still run. The skill
 * probes run only while {@code qlawkus.skills.enabled} is on, since a turn reads the index only then.
 * An instance that is already DOWN skips the write probes: they could not change the verdict, and
 * against a database that hangs rather than refuses, each one would wait out a connection timeout.
 *
 * <p>
 * Each probe goes through a store SPI rather than inspecting a directory or a table, which is what
 * makes the check correct for every backend without a single conditional: markdown creates and
 * deletes a probe file, pgvector asks the server whether the session could write, hybrid does both.
 * A check written against one backend's storage would report a false failure on the others, and the
 * backend is chosen at build time. Reading alone is not enough: a volume mounted read-only, or owned
 * by another uid with world-readable files, passes every {@code load()} and fails on the first write.
 */
@Readiness
public class CognitionReadinessCheck implements HealthCheck {

    static final String NAME = "qlawkus-cognition";

    private final SoulStore soulStore;
    private final UserProfileStore userProfileStore;
    private final SkillStore skillStore;
    private final WorkingMemoryStore workingMemoryStore;
    private final FactStore factStore;
    private final EpisodicStore episodicStore;
    private final ScheduledTaskStore scheduledTaskStore;
    private final OwnerChatStore ownerChatStore;
    private final SessionStore sessionStore;
    private final DurableTaskStateStore durableTaskStateStore;
    private final FeedbackStore feedbackStore;
    private final SkillsConfig skillsConfig;
    private final ApprovalStore approvalStore;
    private final JournalDays journalDays;

    @Inject
    public CognitionReadinessCheck(SoulStore soulStore, UserProfileStore userProfileStore, SkillStore skillStore,
            WorkingMemoryStore workingMemoryStore, FactStore factStore, EpisodicStore episodicStore,
            ScheduledTaskStore scheduledTaskStore, OwnerChatStore ownerChatStore, SessionStore sessionStore,
            DurableTaskStateStore durableTaskStateStore, FeedbackStore feedbackStore, SkillsConfig skillsConfig,
            ApprovalStore approvalStore, JournalDays journalDays) {
        this.soulStore = soulStore;
        this.userProfileStore = userProfileStore;
        this.skillStore = skillStore;
        this.workingMemoryStore = workingMemoryStore;
        this.factStore = factStore;
        this.episodicStore = episodicStore;
        this.scheduledTaskStore = scheduledTaskStore;
        this.ownerChatStore = ownerChatStore;
        this.sessionStore = sessionStore;
        this.durableTaskStateStore = durableTaskStateStore;
        this.feedbackStore = feedbackStore;
        this.skillsConfig = skillsConfig;
        this.approvalStore = approvalStore;
        this.journalDays = journalDays;
    }

    @Override
    public HealthCheckResponse call() {
        boolean skills = skillsConfig.enabled();
        Map<String, String> failures = new LinkedHashMap<>();
        probe(failures, "soul", soulStore::load);
        probe(failures, "owner", userProfileStore::load);
        if (skills) {
            probe(failures, "skills", skillStore::index);
        }
        probe(failures, "workingMemory", workingMemoryStore::verifyWritable);
        if (!failures.isEmpty()) {
            HealthCheckResponseBuilder down = HealthCheckResponse.named(NAME).down();
            failures.forEach(down::withData);
            return down.build();
        }

        Map<String, Runnable> learning = new LinkedHashMap<>();
        learning.put("facts", factStore::verifyWritable);
        learning.put("episodic", episodicStore::verifyWritable);
        learning.put("scheduledTasks", scheduledTaskStore::verifyWritable);
        learning.put("ownerChats", ownerChatStore::verifyWritable);
        learning.put("sessions", sessionStore::verifyWritable);
        learning.put("taskState", durableTaskStateStore::verifyWritable);
        learning.put("feedback", feedbackStore::verifyWritable);
        if (skills) {
            learning.put("skills", skillStore::verifyWritable);
        }
        learning.put("approvals", approvalStore::verifyWritable);
        learning.put("soul", soulStore::verifyWritable);
        learning.put("owner", userProfileStore::verifyWritable);
        List<String> degraded = new ArrayList<>();
        learning.forEach((store, write) -> {
            if (probe(failures, store, write)) {
                degraded.add(store);
            }
        });

        HealthCheckResponseBuilder up = HealthCheckResponse.named(NAME).up();
        failures.forEach(up::withData);
        if (!degraded.isEmpty()) {
            up.withData("degraded", String.join(",", degraded));
        }
        List<JournalDays.Day> failedDays = journalDays.failed();
        if (!failedDays.isEmpty()) {
            up.withData("journalFailedDays", describeFailedDays(failedDays));
        }
        return up.build();
    }

    /**
     * The days whose journal could not be written, each with the class of the cause. A warning, not a failure:
     * the agent answers all the same, it only lacks that day's journal until a later run writes it.
     */
    private static String describeFailedDays(List<JournalDays.Day> days) {
        return days.stream().map(day -> day.date() + " (" + day.error() + ")").collect(Collectors.joining(", "));
    }

    /** Runs one probe, recording its failure under {@code store}; returns whether it failed. */
    private static boolean probe(Map<String, String> failures, String store, Runnable probe) {
        try {
            probe.run();
            return false;
        } catch (RuntimeException e) {
            failures.put(store, describe(e));
            return true;
        }
    }

    /**
     * Renders the failure as type plus message. The message alone is often empty on IO failures, and
     * the value is surfaced on an unauthenticated endpoint, so it stays a summary rather than a stack
     * trace.
     */
    private static String describe(RuntimeException e) {
        String message = e.getMessage();
        return message == null || message.isBlank()
                ? e.getClass().getSimpleName()
                : e.getClass().getSimpleName() + ": " + message;
    }
}
