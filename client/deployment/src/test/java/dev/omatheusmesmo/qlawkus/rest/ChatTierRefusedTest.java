package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;

/** A tier the owner did not permit is refused with no model call. */
@QuarkusTest
@ConnectWireMock
@TestProfile(ChatTierRefusedTest.PrimaryOnly.class)
class ChatTierRefusedTest {

    WireMock wiremock;

    private String token;

    @BeforeEach
    void stubTheModels() {
        wiremock.resetMappings();
        wiremock.resetRequests();
        token = "refused-tier-" + UUID.randomUUID();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.okJson(
                        "{\"model\":\"nomic-embed-text\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.okJson("{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .willReturn(WireMock.okJson(
                        "{\"model\":\"gemma4:e2b\",\"created_at\":\"2026-04-25T00:00:00Z\",\"message\":{\"role\":\"assistant\","
                                + "\"content\":\"from the model\"},\"done\":true,\"prompt_eval_count\":9,\"eval_count\":4}")));
    }

    @Test
    void aTierTheOwnerDidNotPermitFailsWithNoModelCall() {
        given().auth().preemptive().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"fallback\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(403)
                .body("error", containsString("not permitted"))
                .body("error", containsString("fallback"));

        assertEquals(0, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token))).size(),
                "a refused tier must not call a model");
    }

    @Test
    void theStreamingPathRefusesTheSameTier() {
        given().auth().preemptive().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON).accept("text/event-stream")
                .body("{\"message\": \"hello " + token + "\", \"tier\": \"fallback\"}")
                .when().post("/api/chat")
                .then().statusCode(403)
                .body(containsString("not permitted"));

        assertEquals(0, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token))).size());
    }

    public static class PrimaryOnly implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.model.chat-tiers", "primary");
        }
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
