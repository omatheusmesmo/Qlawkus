package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;

/** {@code /api/chat/sync} notes the turn before the model and appends the program's lines after it. */
@QuarkusTest
@ConnectWireMock
class ApiResourceVerificationTest {

    WireMock wiremock;

    @InjectMock
    VerificationNotice notice;

    @BeforeEach
    void stubTheModel() {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed"))
                .willReturn(WireMock.okJson(embedJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings"))
                .willReturn(WireMock.okJson(openAiEmbeddingJson())));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat"))
                .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/x-ndjson")
                        .withBody(textNdjson("from the model"))));
        when(notice.append(any(), anyString())).thenAnswer(call -> call.getArgument(1) + " [checked]");
    }

    @Test
    void theSyncReplyCarriesTheLine() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"hello there\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200)
                .body(containsString("from the model [checked]"));

        verify(notice).begin(any());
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
