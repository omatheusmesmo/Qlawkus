package dev.omatheusmesmo.qlawkus.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkiverse.langchain4j.compaction.TokenBudget;

/**
 * Pins the embedding meters to the operation that can actually fail.
 *
 * <p>
 * The reason these exist: the first cut recorded the fan-out from inside {@code FactChunker},
 * which runs <em>before</em> anything is embedded and therefore had no outcome to report. It passed
 * a hardcoded success, so {@code qlawkus.embedding.facts{outcome="failure"}} was a series that could
 * never appear - and a failed embed is precisely the condition the metric was justified by, since it
 * leaves an orphaned markdown file that aborts the reconcile on the next boot.
 */
class AgentMetersTest {

    private static final String OUTCOME = "outcome";

    @Test
    void countsExecutionSeparatelyFromDeliveryAndNotices() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        for (Stage stage : new Stage[] { Stage.STARTED, Stage.EXECUTION_FAILED, Stage.FAILURE_NOTICE_SENT }) {
            meters.taskTransition(new TaskAuditEvent("task", null, "telegram", stage, null, null, null, null, null));
        }

        assertEquals(1.0, registry.get(AgentMeters.TASK_FIRED).tag(OUTCOME, "execution_failed").counter().count());
        assertEquals(1.0, registry.get(AgentMeters.TASK_DELIVERY).tag(OUTCOME, "notice_sent").counter().count());
        assertEquals(2, registry.getMeters().size());
    }

    /**
     * The regression. An embed that throws must be counted as a failure, because a fact that never
     * embedded is the failure mode the whole embedding metric exists to surface.
     */
    @Test
    void aFailedEmbeddingIsCountedAsAFailure() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        assertThrows(IllegalStateException.class, () -> meters.embedFact(1, () -> {
            throw new IllegalStateException("embedding provider is down");
        }));

        assertEquals(1.0, registry.get(AgentMeters.EMBEDDING_FACTS).tag(OUTCOME, "failure")
                .counter().count(), "a fact that failed to embed must be counted as such");
    }

    /**
     * Telemetry observes, it never swallows. The store's own error handling has to see the original
     * exception with its type and message intact.
     */
    @Test
    void aFailedEmbeddingPropagatesTheOriginalException() {
        AgentMeters meters = new AgentMeters(new SimpleMeterRegistry());

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> meters.embedFact(1, () -> {
                    throw new IllegalStateException("token limit exceeded");
                }));

        assertEquals("token limit exceeded", thrown.getMessage(),
                "the exception must reach the caller unchanged");
    }

    @Test
    void aSuccessfulEmbeddingIsCountedAndReportsItsFanOut() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        meters.embedFact(3, () -> {
        });

        assertEquals(1.0, registry.get(AgentMeters.EMBEDDING_FACTS).tag(OUTCOME, "success")
                .counter().count());
        assertEquals(3.0, registry.get(AgentMeters.EMBEDDING_SEGMENTS).summary().totalAmount(),
                "one fact becoming three segments is the fan-out worth seeing");
    }

    /**
     * A fact split into several segments is one that did not fit the embedding budget whole. A
     * single-segment fact must not be counted, or the series stops meaning anything.
     */
    @Test
    void onlyASplitFactCountsAsOversized() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        meters.embedFact(1, () -> {
        });

        assertNull(registry.find(AgentMeters.EMBEDDING_OVERSIZED).counter(),
                "a fact that fit in one segment was never oversized");

        meters.embedFact(2, () -> {
        });

        assertEquals(1.0, registry.get(AgentMeters.EMBEDDING_OVERSIZED).counter().count());
    }

    /**
     * The gate counter is what tells an operator how often a post-turn generation is being skipped,
     * so each outcome must land under its own question tag.
     */
    @Test
    void aTurnGateOutcomeIsCountedPerQuestion() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        meters.turnGate("durable-fact", AgentMeters.GATE_SKIP);

        assertEquals(1.0, registry.get(AgentMeters.TURN_GATE)
                .tag("question", "durable-fact").tag(OUTCOME, "skip").counter().count());
        assertNull(registry.find(AgentMeters.TURN_GATE).tag("question", "reusable-procedure").counter(),
                "a question that was never gated must not appear");
    }

    /**
     * Without the observability extension there is no registry, and every meter call must be inert
     * rather than a boot failure. The stores construct meters this way outside CDI.
     */
    @Test
    void meteringIsInertWithoutARegistry() {
        AgentMeters meters = AgentMeters.disabled();

        meters.embedFact(2, () -> {
        });

        assertEquals(false, meters.enabled(), "no registry means telemetry stays off");
    }

    /**
     * The approval meters count each outcome under its own series, so a rising {@code refused} count is
     * visible apart from the owner's approvals and denials.
     */
    @Test
    void approvalOutcomesAreCountedSeparately() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        meters.approvalRequest(AgentMeters.APPROVAL_CREATED);
        meters.approvalDecision(AgentMeters.DECISION_APPROVED);
        meters.approvalDecision(AgentMeters.DECISION_DENIED);
        meters.approvalExecution(AgentMeters.EXECUTION_EXECUTED);
        meters.approvalNeedsReview();

        assertEquals(1.0, registry.get(AgentMeters.APPROVAL_REQUESTS).tag(OUTCOME, "created")
                .counter().count());
        assertEquals(1.0, registry.get(AgentMeters.APPROVAL_DECISIONS).tag(OUTCOME, "denied")
                .counter().count());
        assertEquals(1.0, registry.get(AgentMeters.APPROVAL_EXECUTIONS).tag(OUTCOME, "executed")
                .counter().count());
        assertEquals(1.0, registry.get(AgentMeters.APPROVAL_NEEDS_REVIEW).counter().count());
    }

    @Test
    void compactionReportUpdatesCompactionAndTokensSavedMeters() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        CompactionReport report = new CompactionReport(
                "qlawkus-crew-test",
                "crew",
                "pipeline",
                Instant.now(),
                10,
                6,
                20_000,
                7_500,
                TokenBudget.of(32_000),
                Duration.ofMillis(12),
                List.of("pruned 3 outputs"),
                false,
                true);
        meters.onCompaction(report);

        assertEquals(1.0, registry.get(AgentMeters.MEMORY_COMPACTION)
                .tag("profile", "crew")
                .tag("strategy", "pipeline")
                .tag("degraded", "true")
                .tag("fallback", "false")
                .counter()
                .count());
        assertEquals(12_500.0, registry.get(AgentMeters.MEMORY_COMPACTION_TOKENS_SAVED)
                .tag("profile", "crew")
                .counter()
                .count());
        assertEquals(1L, registry.get(AgentMeters.MEMORY_COMPACTION_DURATION)
                .tag("profile", "crew")
                .timer()
                .count());
        assertEquals(12.0, registry.get(AgentMeters.MEMORY_COMPACTION_DURATION)
                .tag("profile", "crew")
                .timer()
                .totalTime(TimeUnit.MILLISECONDS));
    }

    @Test
    void crewWorkerTokensAreCountedWithoutTagsAndNegativeAmountsAreIgnored() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);

        meters.crewWorkerTokens(120);
        meters.crewWorkerTokens(80);
        meters.crewWorkerTokens(-5);

        var counter = registry.get(AgentMeters.CREW_WORKER_TOKENS).counter();
        assertEquals(200.0, counter.count());
        assertEquals(0, counter.getId().getTags().size());
    }
}
