package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Cookie;

import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** The owner marks a reply with one press under it, and takes the mark away with another. */
@QuarkusTest
@WithPlaywright
class ChatReplyMarksBrowserTest {

    private static final String ANSWERED = "data:the answer\n\n";
    private static final String STARTED = "event: session\ndata: {\"id\":\"example-session\",\"turnId\":\"example-turn\"}\n\n";
    private static final String DONE = "event: done\ndata: {\"toolCalls\":0}\n\n";

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    private Page page;
    private final AtomicInteger status = new AtomicInteger(200);
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void signIn() {
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        history("");
        page.route("**/api/sessions/*/turns/*/feedback", (Route route) -> {
            Request request = route.request();
            calls.add(request.method() + " " + request.url().replaceFirst("^.*/api/", "")
                    + (request.postData() == null ? "" : " " + request.postData()));
            route.fulfill(new Route.FulfillOptions().setStatus(status.get()).setContentType("application/json").setBody("{}"));
        });
    }

    @Test
    void oneButtonIsOnAndASecondPressTakesTheMarkAway() {
        ask(STARTED + ANSWERED + DONE);
        assertPressed("false", "false");

        button("Helpful").click();
        assertPressed("true", "false");
        button("Not helpful").click();
        assertPressed("false", "true");
        button("Not helpful").click();
        assertPressed("false", "false");

        String turn = "sessions/example-session/turns/example-turn/feedback";
        assertEquals(List.of("PUT " + turn + " {\"rating\":\"helpful\",\"note\":null}",
                "PUT " + turn + " {\"rating\":\"not_helpful\",\"note\":null}", "DELETE " + turn), calls);
    }

    @Test
    void anEarlierReplyShowsItsMarkAndKeepsItsNote() {
        history("""
                {"role":"user","text":"where is it?","recalledFactIds":[]},
                {"role":"assistant","text":"Looking.","recalledFactIds":[]},
                {"role":"assistant","text":"Room 34.","recalledFactIds":[],"turnId":"example-turn",
                 "feedback":{"rating":"not_helpful","note":"It is room 35."}}""");
        page.navigate(base + "console/chat");

        assertThat(page.locator(".msg-marks")).hasCount(1);
        assertPressed("false", "true");

        button("Helpful").click();
        assertPressed("true", "false");
        assertEquals("{\"rating\":\"helpful\",\"note\":\"It is room 35.\"}", calls.getFirst().replaceFirst("^[^{]*", ""));
    }

    @Test
    void aMarkThatWasNotSavedIsNotShown() {
        status.set(404);
        ask(STARTED + ANSWERED + DONE);

        button("Helpful").click();

        assertThat(page.locator("#chat-error"))
                .hasText("This reply is no longer in the conversation, so it cannot be marked.");
        assertPressed("false", "false");
    }

    @Test
    void aReplyThatWasCutOrStoppedCannotBeMarked() {
        ask(STARTED + ANSWERED);
        assertThat(page.locator(".bubble.is-cut")).hasCount(1);
        ask(STARTED + ANSWERED + "event: cancelled\ndata: {}\n\n");
        assertThat(page.locator(".bubble.is-stopped")).hasCount(1);

        assertThat(page.locator(".msg-marks")).hasCount(0);
    }

    private void ask(String stream) {
        page.route("**/api/chat", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("text/event-stream").setBody(stream)));
        page.navigate(base + "console/chat");
        page.fill("#chat-input", "where is it?");
        page.click("#chat-send");
        assertThat(page.locator(".msg-assistant .bubble")).containsText("the answer");
    }

    private void history(String messages) {
        page.route("**/api/sessions/*/messages*", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("application/json").setBody("{\"sessionId\":\"s\",\"messages\":["
                        + messages + "],\"before\":null,\"compacted\":false,\"truncated\":false}")));
    }

    private void assertPressed(String helpful, String notHelpful) {
        assertThat(button("Helpful")).hasAttribute("aria-pressed", helpful);
        assertThat(button("Not helpful")).hasAttribute("aria-pressed", notHelpful);
    }

    private Locator button(String name) {
        return page.locator(".msg-mark").filter(new Locator.FilterOptions().setHasText(Pattern.compile("^" + name + "$")));
    }
}
