package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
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

        CircuitBreakerMaintenance.get().resetAll();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson("""
                {"object":"list","model":"mock","usage":{"prompt_tokens":1,"total_tokens":1},
                 "data":[{"object":"embedding","index":0,"embedding":%s}]}"""
                .formatted(Collections.nCopies(1024, "0.1")))));
        job.run();

        assertEquals(0, facts.indexStatus().unindexed());
        assertEquals(List.of(FACT), facts.searchBySource("dentist", MemorySource.REMEMBER_TOOL.value(), 5, 0.7));
    }

    @Test
    void theJobIsScheduled() {
        assertNotNull(scheduler.getScheduledJob("fact-index"));
    }
}
