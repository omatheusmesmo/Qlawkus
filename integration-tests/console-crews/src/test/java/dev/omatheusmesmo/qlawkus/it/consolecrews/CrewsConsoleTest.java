package dev.omatheusmesmo.qlawkus.it.consolecrews;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Crews page against a live agent. A crew is started from an owner chat turn whose worker is held open by
 * a delayed WireMock answer, so the page can be read while the crew runs, polled, and cancelled. A finished
 * crew is written straight onto the board, which is how a result with markup in it reaches the page.
 */
@QuarkusTest
@ConnectWireMock
class CrewsConsoleTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";
    private static final String API = "/api/admin/crews";
    private static final String PAGE = "/console/crews";
    private static final String PRIMARY = "/v1/chat/completions";
    private static final String WORKER = "You are a background worker in a crew";
    private static final String BOARD = "target/console-crews/state/crews";
    private static final String FINISHED_ID = "fedcba9876543210";

    WireMock wiremock;

    @BeforeEach
    void stubTheModel() {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        String vector = "[" + "0.01,".repeat(1023) + "0.01]";
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(
                "{\"data\":[{\"embedding\":" + vector + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
    }

    @Test
    void theCrewsPagesRequireCredentials() {
        given().redirects().follow(false).when().get(PAGE).then().statusCode(302)
                .header("Location", endsWith("/console/login"));
        given().redirects().follow(false).when().get(PAGE + "/0123456789abcdef").then().statusCode(302)
                .header("Location", endsWith("/console/login"));
    }

    @Test
    void theSidebarLinksTheCrewsPageAndAnUnknownCrewIsNotFound() {
        console().when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("href=\"/console/crews\""));
        console().when().get(PAGE + "/0123456789abcdef")
                .then().statusCode(404);
    }

    @Test
    void aRunningCrewIsPolledAndCanBeCancelledFromItsPage() throws Exception {
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(4).willReturn(toolCall("owner-start", "startCrew",
                "{\\\"title\\\":\\\"slow report\\\",\\\"tasks\\\":[{\\\"name\\\":\\\"slow\\\",\\\"brief\\\":\\\"Read the slow report.\\\"}]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing("Started crew "))
                .willReturn(answer("Crew is on it.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1).withRequestBody(containing(WORKER))
                .willReturn(answer("never reached").withFixedDelay(30_000)));

        owner().body("{\"message\":\"Check the slow report in the background.\"}").post("/api/chat/sync")
                .then().statusCode(200).body(containsString("Crew is on it."));
        String id = awaitState("RUNNING");

        console().get(PAGE).then().statusCode(200)
                .body(containsString("slow report"))
                .body(containsString("Running"))
                .body(containsString("href=\"" + PAGE + "/" + id + "\""));

        console().get(PAGE + "/" + id).then().statusCode(200)
                .body(containsString("hx-get=\"" + PAGE + "/" + id + "/live\""))
                .body(containsString("every 3s"))
                .body(containsString("hx-post=\"" + API + "/" + id + "/cancel\""))
                .body(containsString("/console/crews.js"))
                .body(containsString("Read the slow report."));

        owner().post(API + "/" + id + "/cancel").then().statusCode(200);

        console().get(PAGE + "/" + id + "/live").then().statusCode(200)
                .body(containsString("Cancelled"))
                .body(containsString("Finished"))
                .body(not(containsString("hx-get")))
                .body(not(containsString("every 3s")))
                .body(not(containsString("data-crew-cancel")));
    }

    @Test
    void aFinishedCrewShowsItsResultAsEscapedTextAndLinksItsApproval() throws IOException {
        Path board = Path.of(BOARD);
        Files.createDirectories(board);
        Files.writeString(board.resolve(FINISHED_ID + ".json"), """
                {"id":"%s","title":"ship check","principal":"owner","createdAt":"2020-01-01T10:00:00Z",
                 "origin":{"memoryId":"qlawkus-rest","providerId":null,"chatId":null},"notified":true,
                 "workers":[{"name":"notes","brief":"Read the notes.",
                   "grant":{"access":"READ","tools":[]},"state":"DONE",
                   "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                   "finishedAt":"2020-01-01T10:00:05Z",
                   "result":"<img src=\\"https://evil.example/pixel.png\\"> <script>alert(1)</script> ![p](https://evil.example/p.png)",
                   "error":null,
                   "approvals":[{"id":"req-9","tool":"scheduleTask","status":"APPROVED","summary":"ok",
                     "decidedAt":"2020-01-01T10:00:04Z"}]}]}
                """.formatted(FINISHED_ID));

        console().get(PAGE).then().statusCode(200)
                .body(containsString("ship check"))
                .body(containsString("Finished"));

        console().get(PAGE + "/" + FINISHED_ID).then().statusCode(200)
                .body(containsString("&lt;img src=&quot;https://evil.example/pixel.png&quot;&gt;"))
                .body(containsString("&lt;script&gt;alert(1)&lt;/script&gt;"))
                .body(containsString("![p](https://evil.example/p.png)"))
                .body(not(containsString("<img")))
                .body(not(containsString("<script>alert")))
                .body(containsString("href=\"/console/approvals#approval-req-9\""))
                .body(not(containsString("hx-get")))
                .body(containsString("Done"));

        console().get(PAGE + "/" + FINISHED_ID + "/live").then().statusCode(200)
                .body(containsString("scheduleTask"))
                .body(containsString("APPROVED"))
                .body(not(containsString("<img")));
    }

    @Test
    void aCrewShowsEachWorkersTokensUsedAndShareAndShareStopReason() throws IOException {
        String id = "0123456789abcde1";
        Path board = Path.of(BOARD);
        Files.createDirectories(board);
        Files.writeString(board.resolve(id + ".json"), """
                {"id":"%s","title":"token check","principal":"owner","createdAt":"2020-01-01T10:00:00Z",
                 "origin":{"memoryId":"qlawkus-rest","providerId":null,"chatId":null},"notified":true,
                 "tokens":310000,
                 "workers":[
                   {"name":"heavy","brief":"Read lots.","grant":{"access":"READ","tools":[]},"state":"CANCELLED",
                    "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                    "finishedAt":"2020-01-01T10:00:25Z","result":"partial findings","error":"budget",
                    "tokens":260000,"approvals":[]},
                   {"name":"light","brief":"Read one.","grant":{"access":"READ","tools":[]},"state":"DONE",
                    "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                    "finishedAt":"2020-01-01T10:00:10Z","result":"done","error":null,
                    "tokens":50000,"approvals":[]}]}
                """.formatted(id));

        console().get(PAGE + "/" + id).then().statusCode(200)
                .body(containsString("260000 / 250000"))
                .body(containsString("50000 / 250000"))
                .body(containsString("Stopped: token share reached (260000 of 250000)."))
                .body(containsString("partial findings"));

        console().get(PAGE + "/" + id + "/live").then().statusCode(200)
                .body(containsString("260000 / 250000"))
                .body(containsString("50000 / 250000"))
                .body(containsString("Stopped: token share reached (260000 of 250000)."));
    }

    private static String awaitState(String state) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var crews = owner().get(API).then().statusCode(200).extract().jsonPath();
            if (state.equals(crews.getString("[0].workers[0].state"))) {
                return crews.getString("[0].id");
            }
            Thread.sleep(100);
        }
        throw new AssertionError("the crew did not reach " + state + " in time");
    }

    private static ResponseDefinitionBuilder toolCall(String callId, String name, String arguments) {
        return okJson("""
                {"id":"x","object":"chat.completion","created":1,"model":"fixture",
                 "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                 "tool_calls":[{"id":"%s","type":"function","function":{"name":"%s","arguments":"%s"}}]}}]}
                """.formatted(callId, name, arguments));
    }

    private static ResponseDefinitionBuilder answer(String content) {
        return okJson("""
                {"id":"x","object":"chat.completion","created":1,"model":"fixture",
                 "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"%s"}}]}
                """.formatted(content));
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic(USER, PASS).contentType("application/json");
    }

    private static RequestSpecification console() {
        String cookie = given().redirects().follow(false)
                .contentType("application/x-www-form-urlencoded")
                .formParam("username", USER)
                .formParam("password", PASS)
                .when().post("/console/login")
                .then().statusCode(302)
                .extract().cookie("quarkus-credential");
        return given().cookie("quarkus-credential", cookie);
    }
}
