package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.guard.canary.Canary;
import dev.omatheusmesmo.qlawkus.tool.shell.PtySessionManager;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Read-only owner view of interactive terminal sessions on the Activity page, plus the authenticated
 * SSE stream that masks configured and planted secrets and ends with the session.
 */
@QuarkusTest
class TerminalsConsoleTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Inject
    PtySessionManager terminals;

    @Inject
    Canary canary;

    private String sessionId;

    @AfterEach
    void closeWhatTheTestStarted() {
        if (sessionId != null) {
            try {
                terminals.closeSession(sessionId);
            } catch (IllegalArgumentException alreadyClosed) {
                sessionId = null;
            }
        }
    }

    @Test
    void theTerminalsPanelAndApiRequireAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/activity/terminals");
        given().when().get("/api/admin/terminals").then().statusCode(401);
        given().when().get("/api/admin/terminals/no-such-session/stream").then().statusCode(401);
    }

    @Test
    void theActivityPageLoadsTheReadOnlyTerminalViewer() {
        ConsoleAuth.session()
                .when().get("/console/activity")
                .then().statusCode(200)
                .body(containsString("hx-get=\"/console/activity/terminals\""))
                .body(containsString("/_static/at/xterm/xterm/css/xterm.css"))
                .body(containsString("/_static/at/xterm/xterm/lib/xterm.js"))
                .body(containsString("/_static/at/xterm/addon-fit/lib/addon-fit.js"))
                .body(containsString("/console/terminals.js"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/_static/at/xterm/xterm/css/xterm.css",
            "/_static/at/xterm/xterm/lib/xterm.js",
            "/_static/at/xterm/addon-fit/lib/addon-fit.js",
            "/console/terminals.js" })
    void everyFileOfTheViewerIsServed(String address) {
        ConsoleAuth.session().when().get(address).then().statusCode(200);
    }

    @Test
    void anUnknownSessionAnswersNotFoundAndThereIsNoWriteRoute() {
        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/terminals/no-such-session/stream")
                .then().statusCode(404)
                .body("error", containsString("No terminal session"));

        int postStatus = given().auth().preemptive().basic(USER, PASS)
                .contentType("application/json")
                .body("{\"input\":\"ls\"}")
                .when().post("/api/admin/terminals/no-such-session/send")
                .statusCode();
        assertTrue(postStatus == 404 || postStatus == 405, "unexpected write status: " + postStatus);
    }

    @Test
    void aRunningSessionIsListedEscapedAndStreamsRedactedOutputUntilExit() throws Exception {
        String planted = canary.value().orElse("");
        String fakeToken = "ghp_1234567890abcdefghij1234567890abcdef";
        String command = planted.isEmpty()
                ? "echo '<b>hello</b> token=" + fakeToken + "'; sleep 1"
                : "echo '<b>hello</b> token=" + fakeToken + " canary=" + planted + "'; sleep 1";
        sessionId = terminals.startSession(command, null, null);

        ConsoleAuth.session()
                .when().get("/console/activity/terminals")
                .then().statusCode(200)
                .body(containsString(sessionId))
                .body(containsString("&lt;b&gt;hello&lt;/b&gt;"))
                .body(not(containsString("<b>hello</b>")))
                .body(containsString("data-watch-terminal=\"" + sessionId + "\""));

        String body = given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/terminals/" + sessionId + "/stream?offset=0")
                .then().statusCode(200)
                .extract().asString();

        assertEquals(true, body.contains("event:output") || body.contains("event: output"), body);
        assertEquals(true, body.contains("event:end") || body.contains("event: end"), body);
        assertTrue(body.contains("token=[redacted]"), body);
        assertFalse(body.contains(fakeToken), body);
        if (!planted.isEmpty()) {
            assertTrue(body.contains("canary=[redacted]"), body);
            assertFalse(body.contains(planted), body);
        }
    }
}
