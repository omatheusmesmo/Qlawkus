package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.logging.CapturedLogs;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import tools.jackson.databind.ObjectMapper;

/**
 * The query is embedded before every reply, so a provider whose embedding model is down used to fail
 * every turn although the chat model answered. The reply must go out, with the facts chosen by their words.
 */
@QuarkusTest
@ConnectWireMock
class RecallOutageTest {

    private static final String REPLY = "{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-04-25T00:00:00Z\","
            + "\"message\":{\"role\":\"assistant\",\"content\":\"still here\"},\"done\":true,\"done_reason\":\"stop\","
            + "\"prompt_eval_count\":9,\"eval_count\":4}";

    private static final String DENTIST = "recall-outage-dentist";
    private static final String EXPIRED = "recall-outage-expired";

    WireMock wiremock;

    @Inject
    AgentService agent;

    @Inject
    WorkingMemoryStore messages;

    @Inject
    AgentConfig config;

    @Inject
    ObjectMapper json;

    private MarkdownFactFiles files;

    @BeforeEach
    void onlyTheChatModelAnswers() {
        files = new MarkdownFactFiles(Path.of(config.facts().root()), json);
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.aResponse()
                .withStatus(400).withHeader("Content-Type", "application/json")
                .withBody("{\"status\":400,\"detail\":\"DEGRADED function cannot be invoked\"}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.notFound()));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).willReturn(WireMock.okJson(REPLY)));
    }

    @AfterEach
    void deleteTheFactsAndCloseCircuits() {
        files.delete(DENTIST);
        files.delete(EXPIRED);
        CircuitBreakerMaintenance.get().resetAll();
    }

    @Test
    void theAgentStillRemembersAFactThatSharesAWordWithTheQuestion() {
        files.write(DENTIST, "User's dentist is in room 34",
                Map.of("source", "remember-tool", FactStore.STORED_AT, "2026-03-02T09:00:00Z"));
        files.write(EXPIRED, "User's dentist is on holiday",
                Map.of("source", "remember-tool", FactExpiry.KEY, FactExpiry.stamp(Instant.EPOCH)));
        try (CapturedLogs logs = new CapturedLogs()) {
            String conversation = "recall-outage-" + UUID.randomUUID();
            assertEquals("still here", agent.chatSync(conversation, "where is my dentist?"));
            assertEquals(List.of(FactChunker.factId("User's dentist is in room 34")),
                    messages.getMessages(conversation).stream().filter(UserMessage.class::isInstance)
                            .flatMap(message -> RecalledFacts.of((UserMessage) message).stream()).toList());

            wiremock.verifyThat(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                    .withRequestBody(WireMock.containing("User's dentist is in room 34"))
                    .withRequestBody(WireMock.containing("2026-03-02T09:00:00Z"))
                    .withRequestBody(WireMock.not(WireMock.containing("on holiday"))));
            List<String> warnings = logs.warnings().stream().map(r -> r.getMessage())
                    .filter(m -> m.startsWith("Memory lookup failed")).toList();
            assertEquals(1, warnings.size(), "the owner can see why recall is less precise: " + warnings);
            assertFalse(warnings.getFirst().contains("dentist"), warnings.getFirst());
        }
    }

    @Test
    void aCrewWorkerGetsNoneOfThoseFacts() {
        files.write(DENTIST, "User's dentist is in room 34", Map.of("source", "remember-tool"));

        agent.chatSync(ConversationId.CREW_PREFIX + UUID.randomUUID(), "where is my dentist?");

        wiremock.verifyThat(0, WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing("User's dentist is in room 34")));
    }
}
