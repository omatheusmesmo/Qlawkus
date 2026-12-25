package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

/**
 * The query is embedded before every reply, so a provider whose embedding model is down used to fail
 * every turn although the chat model answered. The reply must go out without the recalled facts.
 */
@QuarkusTest
@ConnectWireMock
class RecallOutageTest {

    private static final String REPLY = "{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-04-25T00:00:00Z\","
            + "\"message\":{\"role\":\"assistant\",\"content\":\"still here\"},\"done\":true,\"done_reason\":\"stop\","
            + "\"prompt_eval_count\":9,\"eval_count\":4}";

    WireMock wiremock;

    @Inject
    AgentService agent;

    @BeforeEach
    void onlyTheChatModelAnswers() {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.aResponse()
                .withStatus(400).withHeader("Content-Type", "application/json")
                .withBody("{\"status\":400,\"detail\":\"DEGRADED function cannot be invoked\"}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.notFound()));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).willReturn(WireMock.okJson(REPLY)));
    }

    @AfterEach
    void closeCircuits() {
        CircuitBreakerMaintenance.get().resetAll();
    }

    @Test
    void theAgentAnswersWithoutRecalledFacts() {
        String question = "private question " + UUID.randomUUID();
        try (CapturedLogs logs = new CapturedLogs()) {
            assertEquals("still here", agent.chatSync("recall-outage-" + UUID.randomUUID(), question));

            List<String> warnings = logs.warnings().stream().map(r -> r.getMessage())
                    .filter(m -> m.startsWith("Active memory skipped")).toList();
            assertEquals(1, warnings.size(), "the owner can see why nothing was recalled: " + warnings);
            assertFalse(warnings.getFirst().contains("private question"), warnings.getFirst());
        }
    }
}
