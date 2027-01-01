package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * A streamed turn that names a tier keeps that tier after a tool round. The pin has to survive the
 * callback thread that continues the loop, not only the first model call.
 */
@QuarkusTest
@ConnectWireMock
class ChatTierStreamingTest {

    private static final String PRIMARY_MODEL = "gemma4:e2b";
    private static final String FALLBACK_MODEL = "qwen3.5:4b";

    WireMock wiremock;

    private String token;

    @BeforeEach
    void stubAToolTurn() {
        wiremock.resetMappings();
        wiremock.resetRequests();
        token = "stream-tier-" + UUID.randomUUID();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.okJson(embedJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.okJson(openAiEmbeddingJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(10)
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("unrelated"))));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(2)
                .withRequestBody(WireMock.containing(token))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(toolCallNdjson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.matching("(?s).*" + Pattern.quote(token) + ".*\"role\"\\s*:\\s*\"tool\".*"))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("All done."))));
    }

    @Test
    void bothStreamedRoundsStayOnTheChosenTier() {
        String stream = given().auth().preemptive().basic("qlawkus", "qlawkus-test")
                .contentType("application/json").accept("text/event-stream")
                .body("{\"message\": \"load the skill " + token + "\", \"tier\": \"fallback\"}")
                .when().post("/api/chat")
                .then().statusCode(200)
                .extract().asString();

        assertTrue(stream.contains("All done."), stream);

        List<LoggedRequest> calls = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.containing("<turn-context>")));
        assertEquals(2, calls.size(), "the tool round and the answer are two model calls: " + bodies(calls));
        assertTrue(calls.stream().allMatch(call -> call.getBodyAsString().contains(FALLBACK_MODEL)),
                "both streamed rounds must stay on the chosen fallback tier: " + bodies(calls));
        assertTrue(calls.stream().noneMatch(call -> call.getBodyAsString().contains(PRIMARY_MODEL)),
                "a pinned streamed turn never falls back to the primary: " + bodies(calls));
    }

    private static String bodies(List<LoggedRequest> calls) {
        return calls.stream().map(LoggedRequest::getBodyAsString).toList().toString();
    }

    private static String toolCallNdjson() {
        String ts = "2026-04-25T00:00:00Z";
        return "{\"model\":\"qwen3.5:4b\",\"created_at\":\"" + ts + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"viewSkill\","
                + "\"arguments\":{\"name\":\"none\"}}}]},"
                + "\"done\":false}\n"
                + "{\"model\":\"qwen3.5:4b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":5,\"eval_count\":3}\n";
    }

    private static String textNdjson(String text) {
        String ts = "2026-04-25T00:00:01Z";
        return "{\"model\":\"qwen3.5:4b\",\"created_at\":\"" + ts + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text + "\"},\"done\":false}\n"
                + "{\"model\":\"qwen3.5:4b\",\"created_at\":\"" + ts
                + "\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":9,\"eval_count\":4}\n";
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
