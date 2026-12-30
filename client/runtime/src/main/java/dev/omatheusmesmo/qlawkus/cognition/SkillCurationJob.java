package dev.omatheusmesmo.qlawkus.cognition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity.Pair;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

/**
 * Background curation of procedural memory. Skills accumulate under several names for one procedure, so this job takes
 * the ones whose texts are close, asks the model whether they are the same, and proposes one skill for them. It deletes
 * nothing and changes no skill by itself: the owner accepts the proposal or not, and only then the others are archived.
 */
@ApplicationScoped
public class SkillCurationJob {

    static final int MAX_GROUP = 6;
    private static final int MAX_GROUP_CHARS = 2 * LatestTurn.MAX_CHARS;

    private final AgentMeters meters;
    private final SkillStore skillStore;
    private final SkillSimilarity similarity;
    private final SkillMerges merges;
    private final SkillMerger merger;
    private final SkillsConfig config;
    private final ActivityLog activityLog;

    @Inject
    SkillCurationJob(AgentMeters meters, SkillStore skillStore, SkillSimilarity similarity, SkillMerges merges,
            SkillMerger merger, SkillsConfig config, ActivityLog activityLog) {
        this.meters = meters;
        this.skillStore = skillStore;
        this.similarity = similarity;
        this.merges = merges;
        this.merger = merger;
        this.config = config;
        this.activityLog = activityLog;
    }

    @Scheduled(identity = "skill-curation", concurrentExecution = ConcurrentExecution.SKIP, cron = "{qlawkus.skills.curation.cron:0 50 3 * * ?}")
    void curate() {
        if (config.curation().enabled()) {
            WorkloadContext.runAs(WorkloadContext.BATCH,
                    () -> meters.timeJob("skill-curation", this::curateNow));
        }
    }

    /** Settles the merges that were answered and proposes new ones. Returns how many it proposed. */
    public synchronized long curateNow() {
        long startedNanos = System.nanoTime();
        JobLog.Run run = JobLog.start("skill-curation");
        String outcome = "failed";
        try {
            run.count("archived", merges.settle(skillStore));
            long proposed = proposeMerges();
            run.count("proposed", proposed);
            run.finish();
            outcome = "ok";
            return proposed;
        } catch (RuntimeException e) {
            run.fail(e);
            throw e;
        } finally {
            ActivityRecorder.recordJob(activityLog, "skill-curation", outcome, startedNanos);
        }
    }

    private long proposeMerges() {
        List<Pair> pairs = similarity.pairs(this::isEligible);
        Map<String, Skill> skills = pairs.stream().flatMap(pair -> Stream.of(pair.one(), pair.other())).distinct()
                .collect(Collectors.toMap(Function.identity(), name -> skillStore.get(name).orElseThrow()));
        long proposed = 0;
        int calls = 0;
        try {
            for (Pair pair : pairs) {
                if (calls < config.curation().maxCalls() && isUnanswered(pair, skills)) {
                    calls++;
                    proposed += merger.merge(group(pair, pairs, skills)) ? 1 : 0;
                }
            }
        } catch (BulkheadException busy) {
            Log.info("Skill curation stopped early because the background model is busy");
        }
        return proposed;
    }

    /** What the agent may replace by itself, and the model can read whole. Scripts cannot be merged. */
    private boolean isEligible(SkillInfo skill) {
        return skill.state().isInjected() && SkillMerges.isTheAgentsToMerge(skill)
                && skillStore.scriptsOf(skill.name()).isEmpty()
                && skillStore.get(skill.name()).filter(known -> known.body().length() <= LatestTurn.MAX_CHARS).isPresent();
    }

    private boolean isUnanswered(Pair pair, Map<String, Skill> skills) {
        return !merges.isOpen(pair.one()) && !merges.isOpen(pair.other())
                && !merges.isSettled(SkillMerges.hashOf(skills.get(pair.one())), SkillMerges.hashOf(skills.get(pair.other())));
    }

    /**
     * The skill of {@code top} that is close to most others, first, and the ones close to it. The others need not be close
     * to each other, and one that is only close to those is left out: it may have nothing in common with the first.
     */
    private List<Skill> group(Pair top, List<Pair> pairs, Map<String, Skill> skills) {
        List<Pair> open = pairs.stream().filter(pair -> isUnanswered(pair, skills)).toList();
        String center = Stream.of(top.one(), top.other())
                .max(Comparator.comparingLong(name -> open.stream().filter(pair -> pair.has(name)).count())).orElseThrow();
        List<Skill> group = new ArrayList<>(List.of(skills.get(center), skills.get(top.besides(center))));
        int chars = group.stream().mapToInt(skill -> skill.body().length()).sum();
        for (Pair pair : open) {
            if (pair.has(center) && !pair.equals(top) && group.size() < MAX_GROUP) {
                Skill next = skills.get(pair.besides(center));
                if (chars + next.body().length() <= MAX_GROUP_CHARS) {
                    group.add(next);
                    chars += next.body().length();
                }
            }
        }
        return group;
    }
}
