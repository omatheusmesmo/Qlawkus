package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.cognition.review.ContradictionJudge;
import dev.omatheusmesmo.qlawkus.cognition.review.ContradictionJudges;
import dev.omatheusmesmo.qlawkus.cognition.review.DuplicateJudge;
import dev.omatheusmesmo.qlawkus.cognition.review.DuplicateJudges;
import dev.omatheusmesmo.qlawkus.cognition.review.FactContradictions;
import dev.omatheusmesmo.qlawkus.cognition.review.NoContradictionJudge;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.MemoryReviewConfig;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.smallrye.config.ConfigValidationException;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.validator.BeanValidationConfigValidatorImpl;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** The nightly job hands each close pair to the judge, so a correction survives a judge's "no". */
class MemoryReviewJobTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static final String PREFERENCE = "User prefers dark theme in IDE";
    private static final String CORRECTION = "User no longer prefers dark theme in IDE";

    @TempDir
    Path tempDir;

    private MemoryReviewJob jobOver(FactStore store, DuplicateJudge judge) {
        return jobOver(store, judge, AgentMeters.disabled());
    }

    private MemoryReviewJob jobOver(FactStore store, DuplicateJudge judge, AgentMeters meters) {
        return jobOver(store, judge, new NoContradictionJudge(), meters);
    }

    private MemoryReviewJob jobOver(FactStore store, DuplicateJudge judge, ContradictionJudge contradiction,
            AgentMeters meters) {
        AgentConfig agent = mock(RETURNS_DEEP_STUBS);
        when(agent.state().root()).thenReturn(tempDir.resolve("state").toString());
        FactContradictions found = new FactContradictions(agent);
        ContradictionJudges contradictions = new ContradictionJudges(contradiction, found, store, AgentMeters.disabled());
        return new MemoryReviewJob(meters, store, new DuplicateJudges(judge, contradictions, AgentMeters.disabled()),
                found, configBuilder().withDefaultValue("qlawkus.memory-review.max-judge-calls", "1")
                        .build().getConfigMapping(MemoryReviewConfig.class),
                null);
    }

    private static SmallRyeConfigBuilder configBuilder() {
        return new SmallRyeConfigBuilder()
                .withValidator(new BeanValidationConfigValidatorImpl())
                .withMapping(MemoryReviewConfig.class);
    }

    @Test
    void usesTheDefaultBudgetAndRejectsZeroCalls() {
        assertEquals(256, configBuilder().build().getConfigMapping(MemoryReviewConfig.class).maxJudgeCalls());
        assertThrows(ConfigValidationException.class,
                () -> configBuilder().withDefaultValue("qlawkus.memory-review.max-judge-calls", "0").build());
    }

    private MarkdownFactStore storeWithPair() {
        MarkdownFactStore store = new MarkdownFactStore(tempDir.toString(), new PairModel(), JSON);
        store.load();
        store.store(PREFERENCE, Map.of("source", MemorySource.SEMANTIC_EXTRACTOR.value()));
        store.store(CORRECTION, Map.of("source", MemorySource.SEMANTIC_EXTRACTOR.value()));
        return store;
    }

    @Test
    void reviewsTheNearestPairFirstAndResumesPastRejectedPairs() {
        MarkdownFactStore store = storeWithPair();
        String other = "The user now prefers light theme";
        store.store(other, Map.of("source", MemorySource.SEMANTIC_EXTRACTOR.value()));
        List<Set<String>> asked = new ArrayList<>();
        MemoryReviewJob job = jobOver(store, (kept, candidate) -> {
            asked.add(Set.of(kept, candidate));
            return false;
        });

        assertEquals(0, job.reviewNow());
        assertEquals(List.of(Set.of(CORRECTION, other)), asked);
        assertEquals(0, job.reviewNow());
        assertEquals(2, asked.size());
        assertEquals(0, job.reviewNow());
        assertEquals(3, Set.copyOf(asked).size());
        assertEquals(3, store.listFactTexts(10).size());
        assertEquals(0, job.reviewNow());
        assertEquals(asked.get(0), asked.get(3));
    }

    @Test
    void manualReviewSkipsAnActiveScheduledPageAndResumesAtTheNextPair() throws Exception {
        MarkdownFactStore store = storeWithPair();
        store.store("Another preference", Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        var entered = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var asked = new CopyOnWriteArrayList<Set<String>>();
        MemoryReviewJob job = jobOver(store, (kept, candidate) -> {
            asked.add(Set.of(kept, candidate));
            if (asked.size() == 1) {
                entered.countDown();
                release.join();
            }
            return false;
        });

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var scheduled = executor.submit(job::review);
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                assertEquals(0L, executor.submit(job::reviewNow).get(5, TimeUnit.SECONDS));
                assertEquals(1, asked.size());
            } finally {
                release.complete(null);
            }
            scheduled.get(5, TimeUnit.SECONDS);
        }

        assertEquals(0, job.reviewNow());
        assertEquals(2, asked.size());
        assertEquals(2, Set.copyOf(asked).size());
    }

    @Test
    void countsRemainingPairsInLogsAndDeferredRunsInTheMeter() {
        MarkdownFactStore store = storeWithPair();
        store.store("Another preference", Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        var registry = new SimpleMeterRegistry();
        MemoryReviewJob job = jobOver(store, (kept, candidate) -> false, new AgentMeters(registry));
        try (var logs = new CapturedLogs()) {
            job.reviewNow();
            job.reviewNow();
            job.reviewNow();
            var pages = logs.info().stream().map(record -> record.getMessage())
                    .filter(message -> message.startsWith("Job memory-review finished")).toList();
            assertEquals(3, pages.size());
            for (int page = 0; page < pages.size(); page++) {
                assertTrue(pages.get(page).contains("judged=1 remaining=" + (2 - page)), pages.get(page));
            }
            assertEquals(2.0, registry.get(AgentMeters.TURN_GATE)
                    .tags("question", "duplicate-fact", "outcome", "deferred").counter().count());
        } finally {
            registry.close();
        }
    }

    @Test
    void aFailedPageReleasesTheReviewAndLeavesTheCursorInPlace() {
        MarkdownFactStore store = spy(storeWithPair());
        store.store("Another preference", Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        List<Set<String>> asked = new ArrayList<>();
        MemoryReviewJob job = jobOver(store, (kept, candidate) -> {
            asked.add(Set.of(kept, candidate));
            return false;
        });
        job.reviewNow();
        doThrow(new IllegalStateException("store unavailable")).doCallRealMethod().when(store)
                .purgeExpired(any(Instant.class));
        assertThrows(IllegalStateException.class, job::reviewNow);
        job.reviewNow();
        assertEquals(2, asked.size());
        assertEquals(2, Set.copyOf(asked).size());
    }

    @Test
    void aFailedJudgeConsumesTheBudgetAndKeepsTheFacts() {
        MarkdownFactStore store = storeWithPair();
        store.store("Another preference", Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        List<String> asked = new ArrayList<>();
        MemoryReviewJob job = jobOver(store, (kept, other) -> {
            asked.add(other);
            throw new IllegalStateException("model unavailable");
        });

        assertEquals(0, job.reviewNow());
        assertEquals(1, asked.size());
        assertEquals(3, store.listFactTexts(10).size());
    }

    @Test
    void aCorrectionTheJudgeRejectsIsNotPurgedAsADuplicate() {
        MarkdownFactStore store = storeWithPair();

        long removed = jobOver(store, (kept, candidate) -> false).reviewNow();

        assertEquals(0, removed);
        assertEquals(2, store.listFactTexts(10).size());
    }

    @Test
    void aContradictionKeepsBothFactsAndIsReportedWhileBothAreStored() {
        MarkdownFactStore store = storeWithPair();
        MemoryReviewJob job = jobOver(store, (kept, candidate) -> false, (fact, other) -> true, AgentMeters.disabled());
        try (var logs = new CapturedLogs()) {
            assertEquals(0, job.reviewNow());
            assertEquals(2, store.listFactTexts(10).size());
            store.delete(FactChunker.factId(PREFERENCE));
            job.reviewNow();

            assertEquals(List.of("contradictions=1", "contradictions=0"), logs.info().stream()
                    .map(record -> record.getMessage()).filter(message -> message.startsWith("Job memory-review finished"))
                    .map(message -> message.replaceAll(".*(contradictions=\\d+).*", "$1")).toList());
        }
    }

    @Test
    void aRewordingTheJudgeConfirmsIsPurged() {
        MarkdownFactStore store = storeWithPair();

        long removed = jobOver(store, (kept, candidate) -> true).reviewNow();

        assertEquals(1, removed);
    }

    @Test
    void anExpiredFactIsDroppedBeforeAnyJudgeIsAsked() {
        MarkdownFactStore store = storeWithPair();
        store.store("The staging server listens on port 5433", Map.of("source", MemorySource.REMEMBER_TOOL.value(),
                FactExpiry.KEY, FactExpiry.stamp(Instant.now().minusSeconds(60))));
        List<String> asked = new ArrayList<>();

        jobOver(store, (kept, candidate) -> {
            asked.add(kept);
            return false;
        }).reviewNow();

        assertEquals(2, store.listFactTexts(10).size());
        assertTrue(store.listFactTexts(10).stream().noneMatch(text -> text.contains("staging")));
        assertTrue(asked.stream().noneMatch(text -> text.contains("staging")));
    }

    /** The two facts have 0.971 cosine similarity (0.029 distance): a correction a hair over the 0.97 similarity threshold. */
    private static final class PairModel implements EmbeddingModel {

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            List<Embedding> vectors = new ArrayList<>();
            for (TextSegment segment : segments) {
                vectors.add(Embedding.from(segment.text().equals(PREFERENCE) ? new float[] { 1f, 0f }
                        : new float[] { 0.9710f, 0.2390f }));
            }
            return Response.from(vectors);
        }

        @Override
        public int dimension() {
            return 2;
        }
    }
}
