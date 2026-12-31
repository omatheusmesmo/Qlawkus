package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.cognition.review.DuplicateJudges;
import dev.omatheusmesmo.qlawkus.cognition.review.FactContradictions;
import dev.omatheusmesmo.qlawkus.config.MemoryReviewConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

/**
 * Background self-review of long-term memory (inspired by Hermes' self-improvement loop). The
 * write-time hash dedup only catches byte-identical facts, so reworded variants of the same fact
 * accumulate over time. This job periodically removes semantic near-duplicates from the fact store,
 * keeping memory compact and reducing noise injected by active memory. Distance only nominates a
 * pair: a {@link DuplicateJudges judge} must confirm the fact restates the other before it goes,
 * because a correction ("no longer prefers X") is as close to the fact it corrects as a rewording.
 */
@ApplicationScoped
public class MemoryReviewJob {
    private final AgentMeters meters;
    private final FactStore factStore;
    private final DuplicateJudges judges;
    private final FactContradictions contradictions;
    private final MemoryReviewConfig config;
    private final ActivityLog activityLog;

    @Inject
    public MemoryReviewJob(AgentMeters meters, FactStore factStore, DuplicateJudges judges,
            FactContradictions contradictions, MemoryReviewConfig config, ActivityLog activityLog) {
        this.meters = meters;
        this.factStore = factStore;
        this.judges = judges;
        this.contradictions = contradictions;
        this.config = config;
        this.activityLog = activityLog;
    }

    @Scheduled(identity = "memory-review", concurrentExecution = ConcurrentExecution.SKIP, cron = "{qlawkus.memory-review.cron:0 30 3 * * ?}")
    void review() {
        WorkloadContext.runAs(WorkloadContext.BATCH,
                () -> meters.timeJob("memory-review", this::reviewNow));
    }

    private final AtomicBoolean reviewing = new AtomicBoolean();
    private DuplicateReview.Position after = DuplicateReview.Position.START;

    public long reviewNow() {
        if (!reviewing.compareAndSet(false, true))
            return 0;
        try {
            return reviewPage();
        } finally {
            reviewing.set(false);
        }
    }

    private long reviewPage() {
        double similarityThreshold = config.similarityThreshold();
        double maxCosineDistance = 1.0 - similarityThreshold;
        long startedNanos = System.nanoTime();
        JobLog.Run run = JobLog.start("memory-review");
        String outcome = "failed";
        try {
            long expired = factStore.purgeExpired(Instant.now());
            DuplicateReview review = new DuplicateReview(config.maxJudgeCalls(), after, judges::sameFact);
            long removed = factStore.reviewDuplicates(maxCosineDistance, review);
            after = review.next();
            if (!after.equals(DuplicateReview.Position.START))
                meters.turnGate("duplicate-fact", "deferred");
            int contradicting = contradictions.prune(factStore);
            run.count("expired", expired).count("removed", removed).count("threshold", similarityThreshold)
                    .count("judged", review.judged()).count("remaining", review.deferred())
                    .count("contradictions", contradicting);
            run.finish();
            outcome = "ok";
            return removed;
        } catch (RuntimeException e) {
            run.fail(e);
            throw e;
        } finally {
            ActivityRecorder.recordJob(activityLog, "memory-review", outcome, startedNanos);
        }
    }
}
