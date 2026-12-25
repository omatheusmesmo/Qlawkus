package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle.ClearOutcome;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;

/**
 * {@code /reset} on the REST chat (and so the console) clears the conversation itself, on both paths, and never
 * reaches the model: clearing must not depend on the model choosing the {@code clearContext} tool (#797).
 */
@QuarkusTest
@ConnectWireMock
class ApiResourceResetTest {

    WireMock wiremock;

    @Inject
    WorkingMemoryStore store;

    @Inject
    AgentConfig agentConfig;

    @BeforeEach
    void stubTheModel() {
        wiremock.resetMappings();
        wiremock.resetRequests();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.okJson(embedJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.okJson(openAiEmbeddingJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("from the model"))));
    }

    @Test
    void resetOnTheSyncPathClearsTheConversationWithoutTheModel() {
        String conversation = haveATurn();

        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"/reset\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200)
                .body(containsString(ClearOutcome.CLEARED.reply()));

        assertTrue(store.getMessages(conversation).isEmpty());
        assertNoModelRequestCarriedTheCommand();
    }

    @Test
    void resetOnTheStreamingPathClearsTheConversationWithoutTheModel() {
        String conversation = haveATurn();

        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \" /RESET \"}")
                .when().post("/api/chat")
                .then().statusCode(200)
                .body(containsString(ClearOutcome.CLEARED.reply()))
                .body(containsString("event:done"));

        assertTrue(store.getMessages(conversation).isEmpty());
        assertNoModelRequestCarriedTheCommand();
    }

    private String haveATurn() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"hello there\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200);
        String conversation = agentConfig.sharedContext().enabled() ? ConversationId.SHARED : ConversationId.REST;
        assertFalse(store.getMessages(conversation).isEmpty());
        return conversation;
    }

    private void assertNoModelRequestCarriedTheCommand() {
        wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat")))
                .forEach(request -> assertFalse(request.getBodyAsString().toLowerCase().contains("/reset"),
                        "the model received the /reset command"));
    }

    private static String textNdjson(String text) {
        String ts = "2026-04-25T00:00:00Z";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"total_duration\":0,\"eval_count\":1}\n";
    }

    private static String embedJson() {
        return "{\"model\":\"nomic-embed-text\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}";
    }

    private static String openAiEmbeddingJson() {
        return "{\"data\":[{\"embedding\":" + vector(1024)
                + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                embedding.append(",");
            }
            embedding.append("0.01");
        }
        return embedding.append("]").toString();
    }
}
