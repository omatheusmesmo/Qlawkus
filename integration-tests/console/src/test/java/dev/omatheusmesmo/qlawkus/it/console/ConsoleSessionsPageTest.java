package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ConsoleSessionsPageTest {

    @Test
    void pageRequiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/sessions");
    }

    @Test
    void pageRendersSessionsAndActions() {
        ConsoleAuth.session()
                .when().get("/console/sessions")
                .then().statusCode(200)
                .body(containsString("<h1>Sessions</h1>"))
                .body(containsString("hx-post=\"/console/sessions\""))
                .body(containsString("id=\"sessions-rows\""))
                .body(containsString("href=\"/console/sessions\""));
    }

    @Test
    void createFragmentReturnsTableRows() {
        ConsoleAuth.session()
                .header("HX-Request", "true")
                .contentType("application/x-www-form-urlencoded")
                .formParam("title", "Console task")
                .formParam("lifetime", "persistent")
                .when().post("/console/sessions")
                .then().statusCode(200)
                .body(containsString("Console task"))
                .body(containsString("task-"))
                .body(containsString("href=\"/console/chat?sessionId="))
                .body(containsString("hx-post=\"/api/sessions/"))
                .body(containsString("role=\"meter\""))
                .body(containsString("aria-valuemax=\"100\""));
    }
}
