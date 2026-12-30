package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;

/**
 * A message a {@code PreModelHandler} claims is answered by the handler on both REST chat paths and
 * never reaches the model provider. The model is WireMock, so what it received is on record.
 */
@QuarkusTest
@ConnectWireMock
class ApiResourcePreModelTest {

    private static final String PLANTED_CODE = "4/0AQSTgQE-planted-authorization-code";

    WireMock wiremock;

    @Inject
    PasteBackProbeHandler probe;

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
    void aClaimedMessageOnTheSyncPathIsAnsweredWithoutTheModel() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"" + PasteBackProbeHandler.PREFIX + PLANTED_CODE + "\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200)
                .body(containsString(PasteBackProbeHandler.REPLY))
                .body(not(containsString(PLANTED_CODE)));

        assertNoRequestCarriedThePlantedCode();
        assertTheHandlerKnewTheConversation();
    }

    @Test
    void aClaimedMessageOnTheStreamingPathIsAnsweredWithoutTheModel() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"" + PasteBackProbeHandler.PREFIX + PLANTED_CODE + "\"}")
                .when().post("/api/chat")
                .then().statusCode(200)
                .body(containsString(PasteBackProbeHandler.REPLY))
                .body(containsString("event:done"))
                .body(not(containsString(PLANTED_CODE)));

        assertNoRequestCarriedThePlantedCode();
        assertTheHandlerKnewTheConversation();
    }

    @Test
    void aClaimedCaptionOnTheAttachmentPathIsAnsweredWithoutTheModel() {
        given().auth().preemptive().basic("qlawkus", "qlawkus-test")
                .header("X-Qlawkus-Attachments", "1")
                .multiPart("message", PasteBackProbeHandler.PREFIX + PLANTED_CODE)
                .multiPart("attachments", "note.txt", new byte[] { 1, 2, 3 }, "text/plain")
                .when().post("/api/chat")
                .then().statusCode(200)
                .body(containsString(PasteBackProbeHandler.REPLY))
                .body(not(containsString(PLANTED_CODE)));

        assertNoRequestCarriedThePlantedCode();
        assertTheHandlerKnewTheConversation();
    }

    @Test
    void aMessageNobodyClaimsStillReachesTheModel() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"hello there\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200)
                .body(containsString("from the model"));

        assertTrue(wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))).size() >= 1);
    }

    private void assertNoRequestCarriedThePlantedCode() {
        wiremock.find(WireMock.anyRequestedFor(WireMock.anyUrl()))
                .forEach(request -> assertFalse(request.getBodyAsString().contains(PLANTED_CODE),
                        "the model provider received the claimed text on " + request.getUrl()));
    }

    private void assertTheHandlerKnewTheConversation() {
        assertNotNull(probe.origin().memoryId());
        assertEquals("rest", probe.origin().providerId());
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
