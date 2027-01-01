package dev.omatheusmesmo.qlawkus.it.console;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
@ConnectWireMock
@TestProfile(SpecialistsConsoleTest.Profile.class)
class SpecialistsConsoleTest {

    private static final String API = "/api/admin/specialists";
    private static final String PRIMARY = "/v1/chat/completions";
    private static final String OLLAMA = "/api/chat";
    private static final String SHIPPED = "fixture-review";

    WireMock wiremock;

    @Inject
    WorkingMemoryStore memory;

    @BeforeEach
    void resetModelFixtures() {
        memory.deleteMessages(ConversationId.SHARED);
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
    }

    @Test
    void theOwnerCanCreateEditDisableAndRunFromTheCatalog() {
        String id = id();
        given().get(API).then().statusCode(401);
        ConsoleAuth.assertRequiresLogin("/console/specialists");
        given().auth().preemptive().basic("other", "other-test").get(API).then().statusCode(403);
        ConsoleAuth.session().get("/console/specialists").then().statusCode(200)
                .body(containsString("id=\"specialist-editor\""))
                .body(containsString("href=\"/console/specialists\""));
        owner().get("/console/specialists.js").then().statusCode(200)
                .body(containsString("textContent"))
                .body(containsString("Off until you turn it on"));
        owner().get(API).then().statusCode(200).body("models[0]", equalTo("DEFAULT"));
        owner().body(profile("../outside", "Review the supplied changes.", true)).post(API).then().statusCode(400);

        try {
            owner().body(profile(id, "Review the supplied changes.", true)).post(API).then().statusCode(201);
            owner().body(profile(id, "Review the supplied changes.", true)).post(API).then().statusCode(409);
            stubWorker("Review the supplied changes.", "Missing a release note.");
            owner().body(run(id)).post(API + "/runs").then().statusCode(200)
                    .body("[0].status", equalTo("COMPLETE")).body("[0].evidence", equalTo("Missing a release note."));
            wiremock.verifyThat(1, fallbackWorkerCalls()
                    .withRequestBody(containing("Fixture release data")));
            owner().body(profile(id, "Review the revised checklist.", false)).put(API + "/" + id)
                    .then().statusCode(200).body("enabled", equalTo(false));
            owner().body(run(id)).post(API + "/runs").then().statusCode(409);
            wiremock.verifyThat(1, fallbackWorkerCalls());
        } finally {
            owner().delete(API + "/" + id);
        }
    }

    @Test
    void aRoleLeavesAndComesBackAsOneFileAndWaitsForTheOwnerToEnableIt() {
        String id = id();
        given().get(API + "/" + id + "/file").then().statusCode(401);
        given().contentType("text/markdown").body("---").post(API + "/import").then().statusCode(401);
        given().auth().preemptive().basic("other", "other-test").contentType("text/markdown").body("---")
                .post(API + "/import").then().statusCode(403);
        try {
            owner().body(profile(id, "Review the supplied changes.", true)).post(API).then().statusCode(201);
            String file = owner().get(API + "/" + id + "/file").then().statusCode(200)
                    .header("Content-Type", containsString("text/markdown"))
                    .header("Content-Disposition", equalTo("attachment; filename=\"" + id + ".md\""))
                    .extract().asString();
            owner().delete(API + "/" + id).then().statusCode(204);
            owner().get(API + "/" + id + "/file").then().statusCode(404);

            owner().contentType("text/markdown").body(file).post(API + "/import").then().statusCode(201)
                    .body("specialist.id", equalTo(id)).body("specialist.enabled", equalTo(false))
                    .body("specialist.instructions", equalTo("Review the supplied changes."))
                    .body("ignored.size()", equalTo(0));
            owner().body(run(id)).post(API + "/runs").then().statusCode(409);
            owner().contentType("text/markdown").body(file.replace("model:", "tools: [writeFile]\nmodel:"))
                    .post(API + "/import").then().statusCode(400).body("error", containsString("tool"));
        } finally {
            owner().delete(API + "/" + id);
        }
    }

    @Test
    void aShippedRoleRunsAsItIsAndGivesWayToTheOwnersEditUntilItIsRestored() {
        String shipped = "specialists.find { it.id == '" + SHIPPED + "' }";
        wiremock.register(post(urlEqualTo(PRIMARY)).withRequestBody(containing("that has no evidence next to it"))
                .willReturn(okJson("""
                        {"id":"worker","object":"chat.completion","created":1,"model":"fixture",
                         "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                         "content":"One claim has no evidence."}}],
                         "usage":{"prompt_tokens":20,"completion_tokens":5,"total_tokens":25}}
                        """)));
        try {
            owner().get(API).then().statusCode(200).body(shipped + ".origin", equalTo("SHIPPED"))
                    .body(shipped + ".description", equalTo("Finds claims a text makes without evidence"))
                    .body(shipped + ".area", equalTo("Writing")).body(shipped + ".score.passed", equalTo(9))
                    .body(shipped + ".score.runs", equalTo(10)).body(shipped + ".score.model", equalTo("maker/model"));
            owner().body(run(SHIPPED)).post(API + "/runs").then().statusCode(200)
                    .body("[0].evidence", equalTo("One claim has no evidence."));
            owner().delete(API + "/" + SHIPPED).then().statusCode(409).body("error", containsString("Disable it"));
            owner().body(profile(SHIPPED, "Review it my way.", true)).post(API).then().statusCode(409);

            owner().body(profile(SHIPPED, "Review it my way.", true)).put(API + "/" + SHIPPED).then().statusCode(200)
                    .body("origin", equalTo("OVERRIDDEN")).body("shippedChanged", equalTo(false));
            stubWorker("Review it my way.", "Reviewed.");
            owner().body(run(SHIPPED)).post(API + "/runs").then().statusCode(200)
                    .body("[0].evidence", equalTo("Reviewed."));
        } finally {
            owner().delete(API + "/" + SHIPPED);
        }
        owner().get(API).then().statusCode(200).body(shipped + ".origin", equalTo("SHIPPED"))
                .body(shipped + ".instructions", containsString("no evidence"));
    }

    @Test
    void aRoleShippedOffStartsDisabledAndReturnsOffWhenRestored() {
        String id = "finance-statement-reviewer";
        String entry = "specialists.find { it.id == '" + id + "' }";
        try {
            owner().get(API).then().statusCode(200)
                    .body(entry + ".origin", equalTo("SHIPPED"))
                    .body(entry + ".enabled", equalTo(false))
                    .body(entry + ".defaultOff", equalTo(true));
            owner().body(run(id)).post(API + "/runs").then().statusCode(409);

            String instructions = owner().get(API).then().extract().path(entry + ".instructions");
            owner().body(profile(id, instructions, true)).put(API + "/" + id).then().statusCode(200)
                    .body("origin", equalTo("OVERRIDDEN"))
                    .body("enabled", equalTo(true))
                    .body("defaultOff", equalTo(true));
        } finally {
            owner().delete(API + "/" + id);
        }
        owner().get(API).then().statusCode(200)
                .body(entry + ".origin", equalTo("SHIPPED"))
                .body(entry + ".enabled", equalTo(false))
                .body(entry + ".defaultOff", equalTo(true));
    }

    @Test
    void aChatTurnCanCreateItsOwnReusableSpecialist() {
        String id = id();
        String vector = "[" + "0.01,".repeat(1023) + "0.01]";
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(
                "{\"data\":[{\"embedding\":" + vector + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).willReturn(okJson("""
                {"id":"create","object":"chat.completion","created":1,"model":"fixture",
                 "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                 "tool_calls":[{"id":"catalog-create","type":"function","function":{"name":"createSpecialist",
                  "arguments":"{\\"id\\":\\"%s\\",\\"instructions\\":\\"Summarize release notes.\\"}"}}]}}]}
                """.formatted(id))));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1)
                .withRequestBody(containing("Work as a read-only specialist"))
                .withRequestBody(containing("Summarize release notes."))
                .willReturn(okJson("""
                        {"id":"worker","object":"chat.completion","created":1,"model":"fixture",
                         "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                         "content":"The fixture has three changes."}}],
                         "usage":{"prompt_tokens":20,"completion_tokens":5,"total_tokens":25}}
                        """)));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(2)
                .withRequestBody(containing("Created specialist " + id)).willReturn(
                        okJson("""
                                {"id":"run","object":"chat.completion","created":1,"model":"fixture",
                                 "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                                 "tool_calls":[{"id":"catalog-run","type":"function","function":{"name":"runSpecialists",
                                  "arguments":"{\\"specialists\\":\\"%s\\",\\"pattern\\":\\"sequence\\",\\"snapshot\\":\\"Fixture release data\\"}"}}]}}]}
                                """
                                .formatted(id))));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1)
                .withRequestBody(containing("The fixture has three changes."))
                .willReturn(
                        okJson("""
                                {"id":"done","object":"chat.completion","created":1,"model":"fixture",
                                 "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"Specialist ready."}}]}
                                """)));
        try {
            owner().body("{\"message\":\"Create a reusable specialist to summarize release notes.\"}")
                    .post("/api/chat/sync").then().statusCode(200).body(containsString("Specialist ready."));
            wiremock.verifyThat(postRequestedFor(urlEqualTo(PRIMARY))
                    .withRequestBody(containing("Created specialist " + id)));
            wiremock.verifyThat(1, postRequestedFor(urlEqualTo(PRIMARY))
                    .withRequestBody(containing("Work as a read-only specialist"))
                    .withRequestBody(containing("Fixture release data")));
            wiremock.verifyThat(0, fallbackWorkerCalls());
            owner().get(API).then().statusCode(200)
                    .body("specialists.find { it.id == '" + id + "' }.model", equalTo("DEFAULT"));
        } finally {
            owner().delete(API + "/" + id);
        }
    }

    @Test
    void sequencesShareEvidenceAndParallelWorkersReadIndependently() {
        String first = id();
        String second = id();
        try {
            owner().body(profile(first, "Identify release facts.", true)).post(API).then().statusCode(201);
            owner().body(profile(second, "Identify release questions.", true)).post(API).then().statusCode(201);
            stubWorker("Identify release facts.", "The build succeeded.");
            stubWorker("Identify release questions.", "Who approves this release?");
            owner().body(plan("SEQUENCE", first, second)).post(API + "/runs").then().statusCode(200)
                    .body("[0].status", equalTo("COMPLETE")).body("[1].status", equalTo("COMPLETE"));
            wiremock.verifyThat(1, fallbackWorkerCalls()
                    .withRequestBody(containing("Identify release questions."))
                    .withRequestBody(containing("The build succeeded.")));

            wiremock.resetRequests();
            owner().body(plan("PARALLEL", first, second)).post(API + "/runs").then().statusCode(200)
                    .body("[0].specialist", equalTo(first)).body("[1].specialist", equalTo(second));
            wiremock.verifyThat(2, fallbackWorkerCalls());
            wiremock.verifyThat(0, fallbackWorkerCalls()
                    .withRequestBody(containing("Earlier specialist evidence:")));
        } finally {
            owner().delete(API + "/" + first);
            owner().delete(API + "/" + second);
        }
    }

    /** Memory work left over from an earlier chat turn reaches the fallback model too, so only worker calls count. */
    private static RequestPatternBuilder fallbackWorkerCalls() {
        return postRequestedFor(urlEqualTo(OLLAMA)).withRequestBody(containing("Work as a read-only specialist"));
    }

    private void stubWorker(String instructions, String answer) {
        wiremock.register(post(urlEqualTo(OLLAMA)).withRequestBody(containing(instructions)).willReturn(okJson("""
                {"model":"fixture","created_at":"2026-01-01T00:00:00Z","message":{"role":"assistant","content":"%s"},
                 "done":true,"done_reason":"stop","prompt_eval_count":20,"eval_count":5}
                """.formatted(answer))));
    }

    private static String profile(String id, String instructions, boolean enabled) {
        return """
                {"id":"%s","instructions":"%s","model":"FALLBACK","enabled":%s}
                """.formatted(id, instructions, enabled);
    }

    private static String run(String id) {
        return """
                {"pattern":"SEQUENCE","specialists":["%s"],"snapshot":"Fixture release data"}
                """.formatted(id);
    }

    private static String id() {
        return "release-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String plan(String pattern, String first, String second) {
        return """
                {"pattern":"%s","specialists":["%s","%s"],"snapshot":"Fixture release data"}
                """.formatted(pattern, first, second);
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType("application/json");
    }

    public static class Profile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.agent.state.root", "target/console/specialist-state",
                    "qlawkus.agent.tool-search.enabled", "false",
                    "quarkus.security.users.embedded.users.other", "other-test",
                    "quarkus.security.users.embedded.roles.other", "admin",
                    "quarkus.langchain4j.ollama.\"fallback\".base-url",
                    "http://localhost:${quarkus.wiremock.devservices.port}");
        }
    }
}
