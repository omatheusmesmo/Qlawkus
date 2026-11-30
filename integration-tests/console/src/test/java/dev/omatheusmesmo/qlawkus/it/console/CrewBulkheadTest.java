package dev.omatheusmesmo.qlawkus.it.console;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

@QuarkusTest
@ConnectWireMock
@TestProfile(CrewBulkheadTest.Profile.class)
class CrewBulkheadTest {

    private static final String API = "/api/admin/crews";
    private static final String PRIMARY = "/v1/chat/completions";
    private static final String WORKER = "You are a background worker in a crew";

    WireMock wiremock;

    @Test
    void aCrewOfTwoWorkersFinishesWhenTheBatchBulkheadIsOneAndTheCrewIsHeldToOne() throws Exception {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        String vector = "[" + "0.01,".repeat(1023) + "0.01]";
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(
                "{\"data\":[{\"embedding\":" + vector + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(4).willReturn(okJson("""
                {"id":"x","object":"chat.completion","created":1,"model":"fixture",
                 "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                 "tool_calls":[{"id":"owner-start","type":"function","function":{"name":"startCrew",
                 "arguments":"{\\"title\\":\\"two\\",\\"tasks\\":[{\\"name\\":\\"one\\",\\"brief\\":\\"First.\\"},{\\"name\\":\\"two\\",\\"brief\\":\\"Second.\\"}]}"}}]}}]}
                """)));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing("Started crew "))
                .willReturn(answer("Crew is on it.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(2).withRequestBody(containing(WORKER))
                .willReturn(answer("worker finished")));

        owner().body("{\"message\":\"Check it in the background.\"}").post("/api/chat/sync")
                .then().statusCode(200).body(containsString("Crew is on it."));

        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            var crews = owner().get(API).then().statusCode(200).extract().jsonPath();
            if ("DONE".equals(crews.getString("[0].workers[0].state"))
                    && "DONE".equals(crews.getString("[0].workers[1].state"))) {
                return;
            }
            if ("FAILED".equals(crews.getString("[0].workers[0].state"))
                    || "FAILED".equals(crews.getString("[0].workers[1].state"))) {
                throw new AssertionError("a worker failed: " + crews.getString("[0].workers.state"));
            }
            Thread.sleep(100);
        }
        throw new AssertionError("the crew did not finish in time");
    }

    private static ResponseDefinitionBuilder answer(String content) {
        return okJson("""
                {"id":"x","object":"chat.completion","created":1,"model":"fixture",
                 "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"%s"}}]}
                """.formatted(content));
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType("application/json");
    }

    public static class Profile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            String run = "target/console/crew-bulkhead/";
            return Map.of("qlawkus.agent.state.root", run + "state",
                    "qlawkus.agent.facts.root", run + "facts",
                    "qlawkus.agent.episodic.root", run + "journals",
                    "qlawkus.agent.working-memory.root", run + "working-memory",
                    "qlawkus.skills.roots", run + "skills",
                    "qlawkus.agent.tool-search.enabled", "false",
                    "qlawkus.model.workload.batch.max-concurrent", "1",
                    "qlawkus.model.workload.crew.max-concurrent", "1");
        }
    }
}
