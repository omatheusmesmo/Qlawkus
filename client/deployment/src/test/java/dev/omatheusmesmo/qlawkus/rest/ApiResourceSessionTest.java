package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.client.WireMock;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
@ConnectWireMock
class ApiResourceSessionTest {

    private static final String MARKER = "session-marker-";

    WireMock wiremock;

    @Inject
    SessionStore sessionStore;

    @Inject
    WorkingMemoryStore memory;

    @Inject
    AgentConfig agentConfig;

    @BeforeEach
    void stubModel() {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.okJson(embedJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.okJson(openAiEmbeddingJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("not used"))));
    }

    @Test
    void absentSessionIdUsesTheMainSession() {
        String main = agentConfig.sharedContext().enabled() ? ConversationId.SHARED : ConversationId.REST;
        String token = MARKER + UUID.randomUUID();
        stubReply(token, "main reply");

        given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"message\": \"" + token + "\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200).body(equalTo("main reply"));

        assertFalse(memory.getMessages(main).isEmpty());
    }

    @Test
    void explicitSessionUsesItsTranscript() {
        String id = saveTask("Notes session");
        String token = MARKER + UUID.randomUUID();
        stubReply(token, "task reply");

        given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"message\": \"" + token + "\", \"sessionId\": \"" + id + "\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200).body(equalTo("task reply"));

        assertTrue(memory.getMessages(id).stream().anyMatch(m -> m.toString().contains(token)),
                "task session should contain this turn's token");
        String main = agentConfig.sharedContext().enabled() ? ConversationId.SHARED : ConversationId.REST;
        assertTrue(memory.getMessages(main).stream().noneMatch(m -> m.toString().contains(token)),
                "main session should not hold this turn");
    }

    @Test
    void unknownSessionIdReturns404Json() {
        given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"message\": \"hello\", \"sessionId\": \"task-missing\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(404).contentType(ContentType.JSON)
                .body("error", containsString("task-missing"));
    }

    @Test
    void closedSessionIdReturns404Json() {
        String id = saveTask("Closed one");
        Instant now = Instant.now();
        sessionStore.save(sessionStore.findRecorded(id).orElseThrow().closed("owner", now));

        given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"message\": \"hello\", \"sessionId\": \"" + id + "\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(404).contentType(ContentType.JSON)
                .body("error", containsString(id));
    }

    @Test
    void streamEmitsSessionEventFirst() {
        String token = MARKER + UUID.randomUUID();
        stubReply(token, "streamed");

        String stream = given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .accept("text/event-stream")
                .body("{\"message\": \"" + token + "\"}")
                .when().post("/api/chat")
                .then().statusCode(200)
                .extract().asString();

        assertTrue(stream.startsWith("event:session"), "session event must be first: " + stream);
        assertTrue(stream.contains("data:"), stream);
        int sessionIndex = stream.indexOf("event:session");
        int firstData = stream.indexOf("data:");
        assertTrue(sessionIndex < firstData || stream.indexOf("data:", sessionIndex) >= 0);
    }

    private String saveTask(String title) {
        Instant now = Instant.now();
        String id = "task-" + UUID.randomUUID();
        sessionStore.save(new Session(id, SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, title,
                null, null, now, now, now, null, null, List.of()));
        return id;
    }

    private void stubReply(String token, String text) {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson(text))));
    }

    private static String textNdjson(String text) {
        String ts = "2026-04-25T00:00:00Z";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":5,\"eval_count\":3}\n";
    }

    private static String embedJson() {
        return "{\"model\":\"nomic-embed-text\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}";
    }

    private static String openAiEmbeddingJson() {
        return "{\"data\":[{\"embedding\":" + vector(1024)
                + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}";
    }

    private static String vector(int size) {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            values.add("0.01");
        }
        return "[" + String.join(",", values) + "]";
    }
}
