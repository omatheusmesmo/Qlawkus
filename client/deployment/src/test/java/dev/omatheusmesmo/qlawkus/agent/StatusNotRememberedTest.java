package dev.omatheusmesmo.qlawkus.agent;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Locale;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;

/**
 * Verifies that {@code /status} and live status phrases answered through the REST endpoints never
 * call the model and never enter {@link WorkingMemoryStore}.
 */
@QuarkusTest
@ConnectWireMock
class StatusNotRememberedTest {

    WireMock wiremock;

    @Inject
    WorkingMemoryStore workingMemory;

    @Test
    void statusCommandAndLivePhraseLeaveWorkingMemoryAndWireMockUntouched() {
        wiremock.resetRequests();
        int initialSize = workingMemory.getMessages(ConversationId.SHARED).size();

        given().auth().basic("qlawkus", "qlawkus-test")
                .contentType(ContentType.JSON)
                .body("{\"message\": \"/status\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(200)
                .body(containsString("Nothing is running right now."));

        AgentTurn turn = AgentTurn.open(ConversationId.SHARED, "rest", false).request("Deploy release");
        try {
            given().auth().basic("qlawkus", "qlawkus-test")
                    .contentType(ContentType.JSON)
                    .body("{\"message\": \"What are you doing?\"}")
                    .when().post("/api/chat/sync")
                    .then().statusCode(200)
                    .body(containsString("Running ("), containsString("Deploy release"));

            given().auth().basic("qlawkus", "qlawkus-test")
                    .contentType(ContentType.JSON)
                    .body("{\"message\": \"/status\"}")
                    .when().post("/api/chat")
                    .then().statusCode(200)
                    .body(containsString("Running ("), containsString("Deploy release"));
        } finally {
            turn.close("ok");
        }

        assertEquals(initialSize, workingMemory.getMessages(ConversationId.SHARED).size());
        wiremock.find(WireMock.anyRequestedFor(WireMock.anyUrl())).forEach(request -> {
            String body = request.getBodyAsString().toLowerCase(Locale.ROOT);
            assertFalse(body.contains("/status"), "the model received /status: " + body);
            assertFalse(body.contains("what are you doing?"), "the model received live phrase: " + body);
        });
    }
}
