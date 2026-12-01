package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

/**
 * The capability-omission proof for the Crews page: this distribution carries specialists and the console
 * without the console-crews extension, so the page is not served and the sidebar has no link to it.
 */
@QuarkusTest
class ConsoleCrewsAbsentTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Test
    void theCrewsPageIsNotServedWithoutTheExtension() {
        given().auth().preemptive().basic(USER, PASS)
                .when().get("/console/crews")
                .then().statusCode(404);
    }

    @Test
    void theSidebarHasNoCrewsLinkWithoutTheExtension() {
        given().auth().preemptive().basic(USER, PASS)
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(not(containsString("href=\"/console/crews\"")))
                .body(containsString("href=\"/console/approvals\""));
    }
}
