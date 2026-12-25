package dev.omatheusmesmo.qlawkus.it.console;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@ConnectWireMock
@TestProfile(CrewTurnedOffTest.Profile.class)
class CrewTurnedOffTest {

    private static final String PRIMARY = "/v1/chat/completions";

    WireMock wiremock;

    @Test
    void noCrewToolIsOfferedAndNothingIsWritten() {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        String vector = "[" + "0.01,".repeat(1023) + "0.01]";
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(
                "{\"data\":[{\"embedding\":" + vector + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1).willReturn(okJson("""
                {"id":"x","object":"chat.completion","created":1,"model":"fixture",
                 "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"Hello."}}]}
                """)));

        given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType("application/json")
                .body("{\"message\":\"Hello.\"}").post("/api/chat/sync")
                .then().statusCode(200).body(containsString("Hello."));

        wiremock.verifyThat(postRequestedFor(urlEqualTo(PRIMARY)).withRequestBody(containing("\"runSpecialists\"")));
        for (String tool : new String[] { "startCrew", "crewStatus", "cancelCrew" }) {
            wiremock.verifyThat(0, postRequestedFor(urlEqualTo(PRIMARY))
                    .withRequestBody(containing("\"" + tool + "\"")));
        }
        assertTrue(Files.notExists(Path.of("target/console/crew-off/state/crews")));
    }

    public static class Profile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.specialists.crew.enabled", "false",
                    "qlawkus.agent.state.root", "target/console/crew-off/state",
                    "qlawkus.agent.tool-search.enabled", "false");
        }
    }
}
