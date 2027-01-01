package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;

/**
 * A chat request may name a model tier. The owner permits the names in {@code qlawkus.model.chat-tiers}.
 * A refused or unknown name never reaches a model. The usage totals keep the tier that answered.
 */
@QuarkusTest
@ConnectWireMock
class ChatTierTest {

    private static final String PRIMARY_MODEL = "gemma4:e2b";
    private static final String FALLBACK_MODEL = "qwen3.5:4b";

    WireMock wiremock;

    private String token;

    @BeforeEach
    void stubTheModels() {
        wiremock.resetMappings();
        wiremock.resetRequests();
        token = "tier-" + UUID.randomUUID();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.okJson(embedJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.okJson(openAiEmbeddingJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("from the model"))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions"))
                .willReturn(WireMock.okJson(openAiChatJson("from the secondary"))));
    }

    @Test
    void aPermittedFallbackTierAnswersOnTheLocalModel() {
        owner().contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"fallback\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200)
                .body(containsString("from the model"));

        List<LoggedRequest> calls = chatCalls();
        assertTrue(calls.stream().anyMatch(call -> call.getBodyAsString().contains(FALLBACK_MODEL)),
                "the pinned fallback must reach the local model: " + bodies(calls));
        assertTrue(calls.stream().noneMatch(call -> call.getBodyAsString().contains(PRIMARY_MODEL)),
                "a pinned tier never falls back to the primary: " + bodies(calls));
    }

    @Test
    void aPinnedTierThatFailsDoesNotCallAnother() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.containing(FALLBACK_MODEL))
                .willReturn(WireMock.aResponse().withStatus(500).withBody("{\"error\":\"fallback down\"}")));

        owner().contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"fallback\"}")
                .when().post("/api/chat/sync");

        List<LoggedRequest> calls = chatCalls();
        assertTrue(calls.stream().anyMatch(call -> call.getBodyAsString().contains(FALLBACK_MODEL)),
                "the pinned fallback must be the tier that was tried: " + bodies(calls));
        assertTrue(calls.stream().noneMatch(call -> call.getBodyAsString().contains(PRIMARY_MODEL)),
                "a pinned tier that fails must not switch to the primary: " + bodies(calls));
    }

    @Test
    void aPinnedPrimaryIsAskedForItsOwnModelAndNothingElseAnswersForIt() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.containing(PRIMARY_MODEL))
                .willReturn(WireMock.aResponse().withStatus(401).withBody("{\"error\":\"primary refused\"}")));

        owner().contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"primary\"}")
                .when().post("/api/chat/sync");

        List<LoggedRequest> calls = chatCalls();
        assertFalse(calls.isEmpty(), "the pinned primary must be called");
        assertTrue(calls.stream().allMatch(call -> call.getBodyAsString().contains(PRIMARY_MODEL)),
                "a pinned primary keeps its own model name and never falls back: " + bodies(calls));
    }

    @Test
    void anAbsentTierKeepsTheDefaultChain() {
        owner().contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200)
                .body(containsString("from the model"));

        List<LoggedRequest> calls = chatCalls();
        assertTrue(calls.stream().anyMatch(call -> call.getBodyAsString().contains(PRIMARY_MODEL)),
                "with no tier the primary answers: " + bodies(calls));
        assertTrue(calls.stream().noneMatch(call -> call.getBodyAsString().contains(FALLBACK_MODEL)),
                "with no tier the local model stays unused while the primary answers: " + bodies(calls));
    }

    @Test
    void anUnknownTierIsRefusedBeforeAnyModelCall() {
        owner().contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"turbo\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(400)
                .body("error", containsString("Unknown model tier"))
                .body("error", containsString("turbo"));

        assertEquals(0, chatCalls().size(), "an unknown tier must not call a model");
    }

    @Test
    void theSecondaryTierIsRefusedWhenItIsNotConfigured() {
        owner().contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"secondary\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(409)
                .body("error", containsString("secondary"))
                .body("error", containsString("not configured"));

        assertEquals(0, chatCalls().size(), "an unconfigured secondary must not call a model");
        assertEquals(0, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions"))
                .withRequestBody(WireMock.containing(token))).size());
    }

    @Test
    void aStreamingRequestHonoursTheSameTierRules() {
        owner().contentType(ContentType.JSON).accept("text/event-stream")
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"turbo\"}")
                .when().post("/api/chat")
                .then().statusCode(400)
                .body(containsString("Unknown model tier"));

        assertEquals(0, chatCalls().size());
    }

    @Test
    void theTiersEndpointListsThePermittedNames() {
        owner().when().get("/api/chat/tiers")
                .then().statusCode(200)
                .body("tiers", hasItem("primary"))
                .body("tiers", hasItem("fallback"))
                .body("tiers", not(hasItem("secondary")));
    }

    @Test
    void usageShowsTheTierThatAnswered() {
        int before = fallbackCalls();

        owner().contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"fallback\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200);

        assertTrue(fallbackCalls() > before, "usage must count the pinned fallback tier");
    }

    private int fallbackCalls() {
        Integer calls = owner().get("/api/admin/usage").then().statusCode(200).extract()
                .path("lines.findAll { it.tier == 'fallback' && it.origin == 'chat' }.sum { it.calls }");
        return calls == null ? 0 : calls;
    }

    /** The calls of the turn itself. Fact extraction also names the token, later and on the primary model. */
    private List<LoggedRequest> chatCalls() {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.containing("<turn-context>")));
    }

    private static String bodies(List<LoggedRequest> calls) {
        return calls.stream().map(LoggedRequest::getBodyAsString).toList().toString();
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    private static String textNdjson(String text) {
        String ts = "2026-04-25T00:00:00Z";
        return "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"gemma4:e2b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"total_duration\":0,"
                + "\"prompt_eval_count\":9,\"eval_count\":4}\n";
    }

    private static String openAiChatJson(String text) {
        return "{\"id\":\"chatcmpl-tier\",\"object\":\"chat.completion\",\"choices\":[{\"index\":0,"
                + "\"message\":{\"role\":\"assistant\",\"content\":\"" + text + "\"},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":4,\"total_tokens\":13}}";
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
            embedding.append("0.1");
        }
        return embedding.append("]").toString();
    }
}
