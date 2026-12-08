package dev.omatheusmesmo.qlawkus.cognition;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;

/**
 * Pins that a turn in which the model calls {@code clearContext} leaves its conversation empty once the turn
 * ends, on every path a turn takes (the REST call, the REST stream and the runner messaging, routines and tasks
 * use), and that the cleared turn is still in the day the nightly journal reads.
 */
@QuarkusTest
@ConnectWireMock
class ClearContextTurnTest {

    private static final String TS = "2026-04-25T00:00:00Z";

    WireMock wiremock;

    @Inject
    WorkingMemoryStore store;

    @Inject
    AgentRunner runner;

    @Inject
    AgentConfig agentConfig;

    @InjectSpy
    ConversationLifecycle lifecycle;

    private String token;

    @BeforeEach
    void stubAClearContextTurn() {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.okJson(embedJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.okJson(openAiEmbeddingJson())));
        token = "forget-" + UUID.randomUUID();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(10)
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("unrelated"))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(2)
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(clearContextCallNdjson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.matching("(?s).*" + Pattern.quote(token) + ".*\"role\"\\s*:\\s*\"tool\".*"))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("Context cleared."))));
    }

    @Test
    void aSynchronousRestTurnThatAsksToClearLeavesTheConversationEmpty() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType("application/json")
                .body("{\"message\": \"forget all of it " + token + "\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200);

        verify(lifecycle).beforeTurn(restConversation());
        assertCleared(restConversation());
    }

    @Test
    void aStreamedRestTurnThatAsksToClearLeavesTheConversationEmpty() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType("application/json").accept("text/event-stream")
                .body("{\"message\": \"forget all of it " + token + "\"}")
                .when().post("/api/chat")
                .then().statusCode(200);

        verify(lifecycle).beforeTurn(restConversation());
        assertCleared(restConversation());
    }

    @Test
    void aRunnerTurnThatAsksToClearLeavesTheConversationEmpty() {
        String conversation = "telegram:clear-" + token;

        runner.chat(conversation, "forget all of it " + token);

        assertCleared(conversation);
    }

    private void assertCleared(String conversation) {
        assertTrue(store.getMessages(conversation).isEmpty(), "the window is empty for the next message");
        List<ChatMessage> today = store.findByDateRange(LocalDate.now(ZoneOffset.UTC));
        assertTrue(today.stream().anyMatch(m -> m instanceof UserMessage user && user.singleText().contains(token)),
                "the cleared turn is still in the day the journal consolidates");
    }

    private String restConversation() {
        return agentConfig.sharedContext().enabled() ? ConversationId.SHARED : ConversationId.REST;
    }

    private static String clearContextCallNdjson() {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"clearContext\",\"arguments\":{}}}]},"
                + "\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":5,\"eval_count\":3}\n";
    }

    private static String textNdjson(String text) {
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + TS
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":9,\"eval_count\":4}\n";
    }

    private static String embedJson() {
        return "{\"model\":\"nomic-embed-text\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}";
    }

    private static String openAiEmbeddingJson() {
        return "{\"data\":[{\"embedding\":" + vector(1024) + ",\"index\":0}],"
                + "\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            embedding.append(i > 0 ? "," : "").append("0.01");
        }
        return embedding.append("]").toString();
    }
}
