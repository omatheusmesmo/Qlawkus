package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/**
 * Exercises the chat page over HTTP: it is gated by the shared {@code @Authenticated} mechanism,
 * renders the form and loads its script from the console's static resources, and never carries
 * inline script. The streaming itself runs in the browser against {@code POST /api/chat}.
 */
@QuarkusTest
class ChatConsoleTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Test
    void page_requiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/chat");
    }

    @Test
    void page_rendersTheChatFormAndScriptReference() {
        ConsoleAuth.session()
                .when().get("/console/chat")
                .then().statusCode(200)
                .body(containsString("<h1>Chat</h1>"))
                .body(containsString("id=\"chat-form\""))
                .body(containsString("data-endpoint=\"/api/chat\""))
                .body(containsString("data-tool-progress=\"preview\""))
                .body(containsString("<textarea"))
                .body(containsString("src=\"/console/chat.js\""))
                .body(not(containsString("<script>")));
    }

    @Test
    void page_drawsTheContextWindowAsAMeterThatMatchesItsLabel() {
        String html = ConsoleAuth.session()
                .when().get("/console/chat")
                .then().statusCode(200)
                .extract().asString();
        Matcher label = Pattern.compile("aria-label=\"Context window (\\d+) percent used\"").matcher(html);
        Matcher fill = Pattern.compile("class=\"gauge-fill\" style=\"width: (\\d+)%\"").matcher(html);
        assertTrue(label.find(), "the meter names its value for screen readers");
        assertTrue(fill.find(), "the fill is drawn at the same value");
        assertEquals(label.group(1), fill.group(1));
    }

    @Test
    void sharedNav_linksTheChatPage() {
        ConsoleAuth.session()
                .when().get("/console")
                .then().statusCode(200)
                .body(containsString("href=\"/console/chat\""));
    }

    @Test
    void script_isServedAndRendersModelTextWithoutInnerHtml() {
        String script = given().when().get("/console/chat.js")
                .then().statusCode(200)
                .extract().asString();
        assertTrue(script.contains("textContent"));
        assertFalse(script.contains("innerHTML"));
    }

    @Test
    void script_sendsTheToolProgressModeOnBothRequestShapes() {
        String script = given().when().get("/console/chat.js")
                .then().statusCode(200)
                .extract().asString();
        assertTrue(script.contains("toolProgress: mode"), "the JSON body carries the mode");
        assertTrue(script.contains("body.append('toolProgress', mode)"), "the multipart body carries the mode");
    }

    @Test
    void script_turnsSendIntoStopAndCancelsTheTurnById() {
        String script = given().when().get("/console/chat.js")
                .then().statusCode(200)
                .extract().asString();
        assertTrue(script.contains("'/turns/' + turnId + '/cancel'"), "Stop calls the cancel endpoint with the turn id");
        assertTrue(script.contains("event === 'session'"), "the turn id is read from the session event");
        assertTrue(script.contains("sendLabel.textContent = on ? 'Stop' : 'Send'"), "Send turns into Stop while streaming");
    }

    @Test
    void script_stopsOnEscapeAndKeepsThePartialReplyMarkedAsStopped() {
        String script = given().when().get("/console/chat.js")
                .then().statusCode(200)
                .extract().asString();
        assertTrue(script.contains("event.key === 'Escape'"), "Escape does the same as the button");
        assertTrue(script.contains("event === 'cancelled'"), "the cancelled event ends the turn as stopped");
        assertTrue(script.contains("is-stopped"), "the partial reply is marked as stopped");
        assertTrue(script.contains("AbortController"), "a turn stopped before its id arrives is aborted locally");
    }

    @Test
    void page_listsThePermittedModelTiers() {
        ConsoleAuth.session()
                .when().get("/console/chat")
                .then().statusCode(200)
                .body(containsString("id=\"chat-tier\""))
                .body(containsString("class=\"select"));
    }

    @Test
    void script_remembersTheTierAndSendsItWithTheNextMessage() {
        String script = given().when().get("/console/chat.js")
                .then().statusCode(200)
                .extract().asString();
        assertTrue(script.contains("/api/chat/tiers"), "the selector reads the permitted tiers");
        assertTrue(script.contains("qlawkus-chat-tier"), "the choice is kept in the browser");
        assertTrue(script.contains("localStorage"), "the choice survives a reload");
        assertTrue(script.contains("payload.tier"), "the next message carries the selected tier");
    }

    @Test
    void tiersEndpoint_listsThePermittedNames() {
        ConsoleAuth.session()
                .when().get("/api/chat/tiers")
                .then().statusCode(200)
                .body(containsString("primary"));
    }

    @Test
    void page_rendersThePlanModeToggle() {
        ConsoleAuth.session()
                .when().get("/console/chat")
                .then().statusCode(200)
                .body(containsString("id=\"chat-plan-toggle\""))
                .body(containsString("Plan mode"));
    }

    @Test
    void script_syncsThePlanModeToggleWithAdminApi() {
        String script = given().when().get("/console/chat.js")
                .then().statusCode(200)
                .extract().asString();
        assertTrue(script.contains("/api/admin/plan/"), "the toggle talks to the admin plan endpoint");
        assertTrue(script.contains("method: wanted ? 'PUT' : 'DELETE'"), "turning on uses PUT and off uses DELETE");
    }
}
