package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.ObserverMethod;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.ops.StartupReport;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

/** A fact the owner asked to remember while the embedding model was down is found again with no restart. */
@QuarkusTest
@ConnectWireMock
class FactIndexJobTest {

    private static final String FACT = "User's dentist is in room 34";

    WireMock wiremock;

    @Inject
    RememberFactTool remember;

    @Inject
    FactIndexJob job;

    @Inject
    FactStore facts;

    @Inject
    Scheduler scheduler;

    @Inject
    BeanManager beanManager;

    @BeforeEach
    void theEmbeddingModelIsDown() {
        facts.purgeBySource(MemorySource.REMEMBER_TOOL.value());
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.badRequest().withBody("{\"detail\":\"DEGRADED function cannot be invoked\"}")));
    }

    @AfterEach
    void forgetTheFact() {
        facts.purgeBySource(MemorySource.REMEMBER_TOOL.value());
        CircuitBreakerMaintenance.get().resetAll();
    }

    @Test
    void aFactSavedDuringTheOutageIsFoundOnceTheModelIsBack() {
        assertEquals("Stored in long-term memory: " + FACT, remember.rememberFact(FACT, null, "index-job"));
        long waiting = facts.indexStatus().unindexed();
        assertTrue(waiting >= 1);

        job.run();
        assertEquals(waiting, facts.indexStatus().unindexed(), "the model is still down");

        theEmbeddingModelIsBack();
        job.run();

        assertEquals(0, facts.indexStatus().unindexed());
        assertEquals(List.of(FACT), facts.searchBySource("dentist", MemorySource.REMEMBER_TOOL.value(), 5, 0.7));
    }

    @Test
    void whatHasNoEmbeddingAtTheStartIsIndexedWithoutWaitingForTheSchedule() throws InterruptedException {
        remember.rememberFact(FACT, null, "index-job");
        assertTrue(facts.indexStatus().unindexed() >= 1);
        theEmbeddingModelIsBack();

        job.onStart(new StartupEvent());

        waitUntilNothingIsMissing();
    }

    @Test
    void aFactKeptWithoutTheModelIsFoundRightAfter() throws InterruptedException {
        theEmbeddingModelIsBack();
        wiremock.resetRequests();
        facts.keep(FACT, Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        wiremock.verifyThat(0, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings"))
                .withRequestBody(WireMock.containing("room 34")));

        job.runSoon();

        waitUntilNothingIsMissing();
        assertEquals(List.of(FACT), facts.searchBySource("dentist", MemorySource.REMEMBER_TOOL.value(), 5, 0.7));
    }

    private void waitUntilNothingIsMissing() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (facts.indexStatus().unindexed() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(0, facts.indexStatus().unindexed());
    }

    /** The startup report waits for the work started before it, and the indexing can take minutes. */
    @Test
    void theRunOfTheStartComesAfterTheStartupReport() {
        List<Class<?>> order = beanManager.resolveObserverMethods(new StartupEvent()).stream()
                .<Class<?>> map(ObserverMethod::getBeanClass)
                .filter(List.of(StartupReport.class, FactIndexJob.class)::contains)
                .toList();

        assertEquals(List.of(StartupReport.class, FactIndexJob.class), order);
    }

    private void theEmbeddingModelIsBack() {
        CircuitBreakerMaintenance.get().resetAll();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson("""
                {"object":"list","model":"mock","usage":{"prompt_tokens":1,"total_tokens":1},
                 "data":[{"object":"embedding","index":0,"embedding":%s}]}"""
                .formatted(Collections.nCopies(1024, "0.1")))));
    }

    @Test
    void theJobIsScheduled() {
        assertNotNull(scheduler.getScheduledJob("fact-index"));
    }
}
