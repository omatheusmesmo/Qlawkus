package dev.omatheusmesmo.qlawkus.it.consoleskillhub;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/**
 * The capability-omission proof for the Crews page: this distribution has the console without the specialists
 * extension that owns the board, so the page answers 404 and the sidebar has no link to it.
 */
@QuarkusTest
class ConsoleCrewsAbsentTest {

    @Test
    void theCrewsPageIsNotServedWithoutSpecialists() {
        PanelSupport.consoleSession()
                .when().get("/console/crews")
                .then().statusCode(404);
    }

    @Test
    void theSidebarHasNoCrewsLinkWithoutSpecialists() {
        PanelSupport.consoleSession()
                .when().get("/console")
                .then().statusCode(200)
                .body(not(containsString("href=\"/console/crews\"")))
                .body(containsString("href=\"/console/approvals\""));
    }
}
