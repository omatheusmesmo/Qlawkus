package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.tool.shell.JobRegistry;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The owner's view of background jobs on the activity page, and the stop button that goes with it. The page only
 * reads the registry; the stop is the admin endpoint the button posts to, behind the same credential and the same
 * cross-site guard as every other decision the owner takes in the console.
 */
@QuarkusTest
class JobsConsoleTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Inject
    JobRegistry jobs;

    @TestHTTPResource
    URL base;

    @AfterEach
    void stopWhatTheTestStarted() {
        jobs.stopAll("test");
    }

    @Test
    void theJobsPanelRequiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/activity/jobs");
    }

    @Test
    void theActivityPageLoadsThePanel() {
        ConsoleAuth.session()
                .when().get("/console/activity")
                .then().statusCode(200)
                .body(containsString("hx-get=\"/console/activity/jobs\""));
    }

    @Test
    void aRunningJobIsListedWithAStopControlAndItsLabelIsEscaped() {
        JobInfo started = jobs.start("console-conversation", "sleep 30", null, "build <b>all</b>");

        ConsoleAuth.session()
                .when().get("/console/activity/jobs")
                .then().statusCode(200)
                .body(containsString("build &lt;b&gt;all&lt;/b&gt;"))
                .body(containsString("data-state=\"running\""))
                .body(not(containsString("<b>all</b>")))
                .body(containsString("hx-post=\"/api/admin/jobs/" + started.id() + "/stop\""));
    }

    @Test
    void aFinishedJobIsListedWithoutAStopControl() throws Exception {
        JobInfo started = jobs.start("console-conversation", "exit 0", null, "quick");
        while ("running".equals(jobs.status("console-conversation", started.id()).state())) {
            Thread.sleep(50);
        }

        ConsoleAuth.session()
                .when().get("/console/activity/jobs")
                .then().statusCode(200)
                .body(containsString("quick"))
                .body(not(containsString("/api/admin/jobs/" + started.id() + "/stop")));
    }

    @Test
    void theConsolesOwnHtmxStopEndsTheJob() {
        JobInfo started = jobs.start("console-conversation", "sleep 30", null, "long");

        given().auth().preemptive().basic(USER, PASS)
                .header("Origin", base.getProtocol() + "://" + base.getAuthority())
                .header("Sec-Fetch-Site", "same-origin")
                .header("HX-Request", "true")
                .when().post("/api/admin/jobs/" + started.id() + "/stop")
                .then().statusCode(204);

        assertEquals("killed", jobs.status("console-conversation", started.id()).state());
    }

    @Test
    void aCrossSiteStopIsRefusedAndStopsNothing() {
        JobInfo started = jobs.start("console-conversation", "sleep 30", null, "long");

        given().auth().preemptive().basic(USER, PASS)
                .header("Origin", "https://evil.example")
                .header("Sec-Fetch-Site", "cross-site")
                .when().post("/api/admin/jobs/" + started.id() + "/stop")
                .then().statusCode(403);

        assertEquals("running", jobs.status("console-conversation", started.id()).state());
    }

    @Test
    void stoppingWithoutACredentialIsRefused() {
        JobInfo started = jobs.start("console-conversation", "sleep 30", null, "long");

        given()
                .when().post("/api/admin/jobs/" + started.id() + "/stop")
                .then().statusCode(401);

        assertEquals("running", jobs.status("console-conversation", started.id()).state());
    }

    @Test
    void anUnknownIdAnswersNotFound() {
        given().auth().preemptive().basic(USER, PASS)
                .when().post("/api/admin/jobs/no-such-job/stop")
                .then().statusCode(404)
                .body("error", containsString("No job"));
    }
}
