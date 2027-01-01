package dev.omatheusmesmo.qlawkus.it.consolecrews;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;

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
        owner().body("{\"message\":\"/reset\"}").post("/api/chat/sync").then().statusCode(200);
    }

    @AfterEach
    void cancelActiveCrews() throws InterruptedException {
        JsonPath crews = owner().get(API).then().statusCode(200).extract().jsonPath();
        List<String> ids = crews.getList("findAll { it.workers.any { w -> w.state == 'QUEUED' || w.state == 'RUNNING' } }.id");
        if (ids != null) {
            for (String id : ids) {
                owner().post(API + "/" + id + "/cancel");
            }
            for (String id : ids) {
                awaitCrewSettled(id);
            }
        }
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
                .body(containsString("class=\"crew-tiles\""))
                .body(containsString("data-tally=\"active\""))
                .body(containsString("class=\"crew-card"))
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
        Files.writeString(board.resolve(FINISHED_ID + ".json"),
                """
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
                        """
                        .formatted(FINISHED_ID));

        console().get(PAGE).then().statusCode(200)
                .body(containsString("ship check"))
                .body(containsString("Finished"))
                .body(containsString("data-tally=\"finished\""));

        console().get(PAGE + "/" + FINISHED_ID).then().statusCode(200)
                .body(containsString("&lt;img src=&quot;https://evil.example/pixel.png&quot;&gt;"))
                .body(containsString("&lt;script&gt;alert(1)&lt;/script&gt;"))
                .body(containsString("![p](https://evil.example/p.png)"))
                .body(not(containsString("<img")))
                .body(not(containsString("<script>alert")))
                .body(containsString("href=\"/console/approvals#approval-req-9\""))
                .body(not(containsString("hx-get")))
                .body(containsString("data-tone=\"ok\""))
                .body(containsString("Done"));

        console().get(PAGE + "/" + FINISHED_ID + "/live").then().statusCode(200)
                .body(containsString("scheduleTask"))
                .body(containsString("APPROVED"))
                .body(not(containsString("<img")));
    }

    @Test
    void aCrewShowsEachWorkersTokensUsed() throws IOException {
        String id = "0123456789abcde1";
        Path board = Path.of(BOARD);
        Files.createDirectories(board);
        Files.writeString(board.resolve(id + ".json"), """
                {"id":"%s","title":"token check","principal":"owner","createdAt":"2020-01-01T10:00:00Z",
                 "origin":{"memoryId":"qlawkus-rest","providerId":null,"chatId":null},"notified":true,
                 "tokens":310000,
                 "workers":[
                   {"name":"heavy","brief":"Read lots.","grant":{"access":"READ","tools":[]},"state":"DONE",
                    "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                    "finishedAt":"2020-01-01T10:00:25Z","result":"full findings","error":null,
                    "tokens":260000,"approvals":[]},
                   {"name":"light","brief":"Read one.","grant":{"access":"READ","tools":[]},"state":"DONE",
                    "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                    "finishedAt":"2020-01-01T10:00:10Z","result":"done","error":null,
                    "tokens":50000,"approvals":[]}]}
                """.formatted(id));

        console().get(PAGE + "/" + id).then().statusCode(200)
                .body(containsString("260000"))
                .body(containsString("50000"))
                .body(containsString("full findings"));

        console().get(PAGE + "/" + id + "/live").then().statusCode(200)
                .body(containsString("260000"))
                .body(containsString("50000"));
    }

    @Test
    void aFailedCrewWaitsOnTheWaitingPageWithALinkToItsOwnPage() throws IOException {
        String id = "0123456789abcde3";
        Path board = Path.of(BOARD);
        Files.createDirectories(board);
        Files.writeString(board.resolve(id + ".json"), """
                {"id":"%s","title":"waiting check","principal":"owner","createdAt":"2020-01-01T10:00:00Z",
                 "origin":{"memoryId":"qlawkus-rest","providerId":null,"chatId":null},"notified":true,
                 "workers":[{"name":"notes","brief":"Read the waiting notes.",
                   "grant":{"access":"READ","tools":[]},"state":"FAILED",
                   "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                   "finishedAt":"2020-01-01T10:00:05Z","result":null,"error":"IllegalStateException",
                   "approvals":[]}]}
                """.formatted(id));

        console().get("/console/waiting").then().statusCode(200)
                .body(containsString("data-id=\"" + id + "\""))
                .body(containsString("data-kind=\"crew-stopped\""))
                .body(containsString("waiting check"))
                .body(containsString("href=\"/console/crews/" + id + "\""))
                .body(not(containsString("Read the waiting notes.")));
    }

    @Test
    void workerQuestionBoxEscapesHtmlShowsWarningAndHandlesOptionsFreeTextAndSecretRefusal() throws Exception {
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(5).willReturn(toolCall("owner-start", "startCrew",
                "{\\\"title\\\":\\\"question refusal\\\",\\\"tasks\\\":[{\\\"name\\\":\\\"ask\\\",\\\"brief\\\":\\\"Ask first.\\\"}]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(4).withRequestBody(containing("Started crew "))
                .willReturn(answer("Started.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing(WORKER))
                .willReturn(toolCall("ask-1", "askOwner",
                        "{\\\"question\\\":\\\"<script>alert(1)</script> Pick repo?\\\",\\\"options\\\":[\\\"repo-a\\\",\\\"repo-b\\\"]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1)
                .withRequestBody(containing(WORKER))
                .withRequestBody(containing("refused because it looked like a secret"))
                .willReturn(answer("Continued without secret.")));

        owner().body("{\"message\":\"Run question refusal.\"}").post("/api/chat/sync").then().statusCode(200);
        String refusedCrewId = awaitQuestionState("question refusal", "PENDING");
        String refusedQid = firstQuestionId(refusedCrewId);

        console().get(PAGE + "/" + refusedCrewId).then().statusCode(200)
                .body(containsString(
                        "Question from a background worker. It may be based on content it read; never reply with a password or a secret."))
                .body(containsString("&lt;script&gt;alert(1)&lt;/script&gt; Pick repo?"))
                .body(not(containsString("<script>alert")))
                .body(containsString("repo-a"))
                .body(containsString("repo-b"))
                .body(containsString("action=\"" + PAGE + "/" + refusedCrewId + "/questions/" + refusedQid + "/answer\""));

        console().header("HX-Request", "true")
                .formParam("answer", "sk-ant-secretvalue123456")
                .post(PAGE + "/" + refusedCrewId + "/questions/" + refusedQid + "/answer")
                .then().statusCode(400)
                .body("error", containsString("secret"));

        awaitCrewSettled(refusedCrewId);
        console().get(PAGE + "/" + refusedCrewId + "/live").then().statusCode(200)
                .body(containsString("Refused"))
                .body(not(containsString("sk-ant-secretvalue123456")))
                .body(not(containsString("data-worker-question")));

        wiremock.resetToDefaultMappings();
        stubTheModel();
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(5).willReturn(toolCall("owner-start-2", "startCrew",
                "{\\\"title\\\":\\\"question options\\\",\\\"tasks\\\":[{\\\"name\\\":\\\"pick\\\",\\\"brief\\\":\\\"Ask option.\\\"}]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(4)
                .withRequestBody(containing("Run question options."))
                .withRequestBody(containing("Started crew "))
                .willReturn(answer("Started.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing(WORKER))
                .willReturn(toolCall("ask-2", "askOwner",
                        "{\\\"question\\\":\\\"Which target?\\\",\\\"options\\\":[\\\"staging\\\",\\\"prod\\\"]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1)
                .withRequestBody(containing(WORKER))
                .withRequestBody(containing("Owner's answer: staging"))
                .willReturn(answer("Deployed to staging.")));

        owner().body("{\"message\":\"Run question options.\"}").post("/api/chat/sync").then().statusCode(200);
        String optionCrewId = awaitQuestionState("question options", "PENDING");
        String optionQid = firstQuestionId(optionCrewId);

        console().header("HX-Request", "true")
                .formParam("optionIndex", "0")
                .post(PAGE + "/" + optionCrewId + "/questions/" + optionQid + "/answer")
                .then().statusCode(200)
                .header("X-Crew-Notice", containsString("Answered"))
                .body(containsString("Answered"))
                .body(containsString("staging"));

        console().header("HX-Request", "true")
                .formParam("answer", "prod")
                .post(PAGE + "/" + optionCrewId + "/questions/" + optionQid + "/answer")
                .then().statusCode(409)
                .body("error", containsString("already closed"));

        awaitCrewSettled(optionCrewId);
        console().get(PAGE + "/" + optionCrewId + "/live").then().statusCode(200)
                .body(containsString("Deployed to staging."))
                .body(containsString("staging"));

        wiremock.resetToDefaultMappings();
        stubTheModel();
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(5).willReturn(toolCall("owner-start-3", "startCrew",
                "{\\\"title\\\":\\\"question freetext\\\",\\\"tasks\\\":[{\\\"name\\\":\\\"free\\\",\\\"brief\\\":\\\"Ask free text.\\\"}]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(4)
                .withRequestBody(containing("Run question freetext."))
                .withRequestBody(containing("Started crew "))
                .willReturn(answer("Started.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing(WORKER))
                .willReturn(toolCall("ask-3", "askOwner", "{\\\"question\\\":\\\"Which branch?\\\"}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1)
                .withRequestBody(containing(WORKER))
                .withRequestBody(containing("Owner's answer: release-2"))
                .willReturn(answer("Checked release-2.")));

        owner().body("{\"message\":\"Run question freetext.\"}").post("/api/chat/sync").then().statusCode(200);
        String freeCrewId = awaitQuestionState("question freetext", "PENDING");
        String freeQid = firstQuestionId(freeCrewId);

        console().formParam("answer", "release-2")
                .post(PAGE + "/" + freeCrewId + "/questions/" + freeQid + "/answer")
                .then().statusCode(200)
                .body(containsString("Answered"))
                .body(containsString("release-2"));

        awaitCrewSettled(freeCrewId);
        console().get(PAGE + "/" + freeCrewId + "/live").then().statusCode(200)
                .body(containsString("Checked release-2."))
                .body(containsString("release-2"));
    }

    @Test
    void ownerNoteBoxesSendCrewAndWorkerNotesAndShowDeliveryStatuses() throws Exception {
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(6).willReturn(toolCall("owner-start", "startCrew",
                "{\\\"title\\\":\\\"note check\\\",\\\"tasks\\\":[{\\\"name\\\":\\\"first\\\",\\\"brief\\\":\\\"Do first.\\\"},{\\\"name\\\":\\\"second\\\",\\\"brief\\\":\\\"Do second.\\\",\\\"after\\\":[\\\"first\\\"]}]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(5).withRequestBody(containing("Started crew "))
                .willReturn(answer("Started.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(4).withRequestBody(containing(WORKER))
                .withRequestBody(containing("Do first."))
                .willReturn(toolCall("ask-first", "askOwner", "{\\\"question\\\":\\\"Pause first?\\\"}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing(WORKER))
                .withRequestBody(containing("Owner's answer: go"))
                .willReturn(toolCall("glob-first", "glob", "{\\\"pattern\\\":\\\"*\\\"}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(2).withRequestBody(containing(WORKER))
                .withRequestBody(containing("Check tool output"))
                .willReturn(answer("First finished with note.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(2).withRequestBody(containing(WORKER))
                .withRequestBody(containing("Do second."))
                .willReturn(answer("Second finished without tool.").withFixedDelay(1500)));

        owner().body("{\"message\":\"Run note check.\"}").post("/api/chat/sync").then().statusCode(200);
        String crewId = awaitQuestionState("note check", "PENDING");
        String firstQid = firstQuestionId(crewId);

        console().header("HX-Request", "true")
                .formParam("note", "Focus on pricing")
                .post(PAGE + "/" + crewId + "/notes")
                .then().statusCode(200)
                .body(containsString("Focus on pricing"))
                .body(containsString("queued"));

        console().header("HX-Request", "true")
                .formParam("note", "Check tool output")
                .post(PAGE + "/" + crewId + "/workers/first/notes")
                .then().statusCode(200)
                .body(containsString("Check tool output"))
                .body(containsString("queued"));

        console().formParam("answer", "go")
                .post(PAGE + "/" + crewId + "/questions/" + firstQid + "/answer")
                .then().statusCode(200);

        awaitWorkerState(crewId, "second", "RUNNING");
        console().header("HX-Request", "true")
                .formParam("note", "Too late for tool")
                .post(PAGE + "/" + crewId + "/workers/second/notes")
                .then().statusCode(200)
                .body(containsString("Too late for tool"))
                .body(containsString("queued"));

        awaitCrewSettled(crewId);
        console().get(PAGE + "/" + crewId + "/live").then().statusCode(200)
                .body(containsString("Focus on pricing"))
                .body(containsString("Check tool output"))
                .body(containsString("Too late for tool"))
                .body(containsString("delivered"))
                .body(containsString("undelivered"));
    }

    @Test
    void perWorkerCancelStopsOnlyTargetWorkerAndRetryRerunsFailedWorkerAndRejectsDone() throws Exception {
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(5).willReturn(toolCall("owner-start", "startCrew",
                "{\\\"title\\\":\\\"worker control\\\",\\\"tasks\\\":[{\\\"name\\\":\\\"alpha\\\",\\\"brief\\\":\\\"Do alpha.\\\"},{\\\"name\\\":\\\"beta\\\",\\\"brief\\\":\\\"Do beta.\\\"}]}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(4).withRequestBody(containing("Started crew "))
                .willReturn(answer("Started.")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing(WORKER))
                .withRequestBody(containing("Do alpha."))
                .willReturn(toolCall("ask-alpha", "askOwner", "{\\\"question\\\":\\\"Hold alpha?\\\"}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(3).withRequestBody(containing(WORKER))
                .withRequestBody(containing("Do beta."))
                .willReturn(toolCall("ask-beta", "askOwner", "{\\\"question\\\":\\\"Hold beta?\\\"}")));
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1).withRequestBody(containing(WORKER))
                .withRequestBody(containing("Owner's answer: continue-beta"))
                .willReturn(answer("Beta done.")));

        owner().body("{\"message\":\"Run worker control.\"}").post("/api/chat/sync").then().statusCode(200);
        String crewId = awaitCrewTitle("worker control");
        awaitWorkerQuestionId(crewId, "alpha", "PENDING");
        String betaQid = awaitWorkerQuestionId(crewId, "beta", "PENDING");

        console().get(PAGE + "/" + crewId + "/live").then().statusCode(200)
                .body(containsString(PAGE + "/" + crewId + "/workers/alpha/cancel"))
                .body(containsString(PAGE + "/" + crewId + "/workers/beta/cancel"));

        console().header("HX-Request", "true")
                .post(PAGE + "/" + crewId + "/workers/alpha/cancel")
                .then().statusCode(200)
                .body(containsString("Cancelled"));

        JsonPath afterCancel = owner().get(API + "/" + crewId).then().statusCode(200).extract().jsonPath();
        String alphaState = afterCancel.getString("workers.find { it.name == 'alpha' }.state");
        String betaState = afterCancel.getString("workers.find { it.name == 'beta' }.state");
        assertEquals("CANCELLED", alphaState);
        assertEquals("RUNNING", betaState);

        console().formParam("answer", "continue-beta")
                .post(PAGE + "/" + crewId + "/questions/" + betaQid + "/answer")
                .then().statusCode(200);
        awaitCrewSettled(crewId);

        String retryCrewId = "0123456789abcde2";
        Path board = Path.of(BOARD);
        Files.createDirectories(board);
        Files.writeString(board.resolve(retryCrewId + ".json"), """
                {"id":"%s","title":"retry check","principal":"owner","createdAt":"2020-01-01T10:00:00Z",
                 "origin":{"memoryId":"qlawkus-rest","providerId":null,"chatId":null},"notified":true,
                 "workers":[
                   {"name":"broken","brief":"Retry me.","grant":{"access":"READ","tools":[]},"state":"FAILED",
                    "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                    "finishedAt":"2020-01-01T10:00:02Z","result":null,"error":"IllegalStateException","approvals":[]},
                   {"name":"good","brief":"Already done.","grant":{"access":"READ","tools":[]},"state":"DONE",
                    "queuedAt":"2020-01-01T10:00:00Z","startedAt":"2020-01-01T10:00:01Z",
                    "finishedAt":"2020-01-01T10:00:02Z","result":"ok","error":null,"approvals":[]}]}
                """.formatted(retryCrewId));

        wiremock.resetToDefaultMappings();
        stubTheModel();
        wiremock.register(post(urlEqualTo(PRIMARY)).atPriority(1)
                .withRequestBody(containing(WORKER))
                .withRequestBody(containing("Try again carefully"))
                .willReturn(answer("Fixed on retry.")));

        console().get(PAGE + "/" + retryCrewId).then().statusCode(200)
                .body(containsString("action=\"" + PAGE + "/" + retryCrewId + "/workers/broken/retry\""))
                .body(not(containsString(PAGE + "/" + retryCrewId + "/workers/good/retry")));

        console().header("HX-Request", "true")
                .formParam("note", "Try again carefully")
                .post(PAGE + "/" + retryCrewId + "/workers/good/retry")
                .then().statusCode(400)
                .body("error", containsString("DONE"));

        console().header("HX-Request", "true")
                .formParam("note", "Try again carefully")
                .post(PAGE + "/" + retryCrewId + "/workers/broken/retry")
                .then().statusCode(200);

        awaitCrewSettled(retryCrewId);
        console().get(PAGE + "/" + retryCrewId + "/live").then().statusCode(200)
                .body(containsString("Fixed on retry."))
                .body(containsString("Try again carefully"))
                .body(containsString("delivered"));
    }

    private static String awaitCrewTitle(String title) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            JsonPath crews = owner().get(API).then().statusCode(200).extract().jsonPath();
            String id = crews.getString("find { it.title == '" + title + "' }.id");
            if (id != null) {
                return id;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("crew did not appear: " + title);
    }

    private static String awaitQuestionState(String title, String state) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            JsonPath crews = owner().get(API).then().statusCode(200).extract().jsonPath();
            String id = crews.getString("find { it.title == '" + title
                    + "' && it.workers.any { w -> w.questions.any { q -> q.state == '" + state + "' } } }.id");
            if (id != null) {
                return id;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("question did not reach " + state + " for " + title);
    }

    private static String firstQuestionId(String crewId) {
        JsonPath crew = owner().get(API + "/" + crewId).then().statusCode(200).extract().jsonPath();
        return crew.getString("workers[0].questions[0].id");
    }

    private static String awaitWorkerQuestionId(String crewId, String workerName, String state)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            JsonPath crew = owner().get(API + "/" + crewId).then().statusCode(200).extract().jsonPath();
            String qid = crew.getString(
                    "workers.find { it.name == '" + workerName + "' }.questions.find { it.state == '" + state + "' }.id");
            if (qid != null) {
                return qid;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("worker " + workerName + " question did not reach " + state);
    }

    private static void awaitWorkerState(String crewId, String workerName, String state) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            JsonPath crew = owner().get(API + "/" + crewId).then().statusCode(200).extract().jsonPath();
            String current = crew.getString("workers.find { it.name == '" + workerName + "' }.state");
            if (state.equals(current)) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("worker " + workerName + " did not reach " + state);
    }

    private static void awaitCrewSettled(String crewId) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            JsonPath crew = owner().get(API + "/" + crewId).then().statusCode(200).extract().jsonPath();
            Boolean active = crew.getBoolean("workers.any { it.state == 'QUEUED' || it.state == 'RUNNING' }");
            if (Boolean.FALSE.equals(active)) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("crew did not settle in time: " + crewId);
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
