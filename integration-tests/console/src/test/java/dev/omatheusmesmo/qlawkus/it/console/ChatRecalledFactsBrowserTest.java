package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Cookie;

import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** Under a reply the owner sees how many facts the model was given, and which ones once the line is opened. */
@QuarkusTest
@WithPlaywright
class ChatRecalledFactsBrowserTest {

    private static final String DENTIST = "a".repeat(64);
    private static final String GONE = "b".repeat(64);

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    private Page page;
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void signIn() {
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        history("");
        fact(DENTIST, 200, "{\"text\":\"The dentist is in room 34\",\"source\":\"remember-tool\"}");
        fact(GONE, 404, "{\"error\":\"No fact with that id\"}");
    }

    @Test
    void theFactsAreReadOnlyWhenTheLineIsOpened() {
        replyWith("\"" + DENTIST + "\",\"" + GONE + "\"");

        Locator line = page.locator(".msg-assistant .msg-recalled");
        assertThat(line.locator("summary")).hasText("2 memories used");
        assertEquals(List.of(), asked);

        line.locator("summary").click();

        assertThat(line.locator("li")).hasCount(2);
        assertThat(line.locator("li a")).hasText("The dentist is in room 34");
        assertThat(line.locator("li a")).hasAttribute("href", "/console/memory?fact=" + DENTIST);
        assertThat(line.locator("li").nth(1)).hasText("Forgotten or corrected since");

        line.locator("summary").click();
        line.locator("summary").click();
        assertThat(line.locator("li a")).isVisible();
        assertEquals(2, asked.size());
    }

    @Test
    void aReplyWithNoFactsHasNoLine() {
        replyWith("");

        assertThat(page.locator(".msg-assistant .bubble")).containsText("the answer");
        assertThat(page.locator(".msg-recalled")).hasCount(0);
    }

    @Test
    void anEarlierReplyHasItsLineToo() {
        history("""
                {"role":"user","text":"where is it?","recalledFactIds":[]},
                {"role":"assistant","text":"Room 34.","recalledFactIds":["%s"]}""".formatted(DENTIST));
        page.navigate(base + "console/chat");

        assertThat(page.locator(".msg-user .msg-recalled")).hasCount(0);
        assertThat(page.locator(".msg-assistant .msg-recalled summary")).hasText("1 memory used");
    }

    @Test
    void whatAFactSaysIsTextAndALongOneIsCut() {
        fact(DENTIST, 200, "{\"text\":\"<img src=x onerror='window.__pwned=1'>" + "x".repeat(300)
                + "\",\"source\":\"semantic-extractor\"}");
        replyWith("\"" + DENTIST + "\"");
        page.locator(".msg-recalled summary").click();

        assertThat(page.locator(".msg-recalled li a")).hasText(Pattern.compile("^<img src=x .*x\\.\\.\\.$"));
        assertThat(page.locator(".msg-recalled img")).hasCount(0);
        assertEquals(Boolean.TRUE, page.evaluate("window.__pwned === undefined"));
    }

    @Test
    void aFactThatCouldNotBeReadIsAskedForAgain() {
        AtomicBoolean down = new AtomicBoolean(true);
        page.route("**/api/admin/memory/facts/" + DENTIST, (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(down.get() ? 503 : 200).setContentType("application/json").setBody("{\"text\":\"Back\"}")));
        replyWith("\"" + DENTIST + "\"");
        Locator line = page.locator(".msg-recalled");
        line.locator("summary").click();
        assertThat(line.locator("li")).hasText("Could not load");

        down.set(false);
        line.locator("summary").click();
        line.locator("summary").click();

        assertThat(line.locator("li a")).hasText("Back");
    }

    private void replyWith(String ids) {
        page.route("**/api/chat", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("text/event-stream")
                .setBody("data:the answer\n\nevent: done\ndata: {\"toolCalls\":0,\"recalledFactIds\":[" + ids + "]}\n\n")));
        page.navigate(base + "console/chat");
        page.fill("#chat-input", "where is my dentist?");
        page.click("#chat-send");
        assertThat(page.locator(".msg-assistant .bubble")).containsText("the answer");
    }

    private void history(String messages) {
        page.route("**/api/sessions/*/messages*", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("application/json").setBody("{\"sessionId\":\"s\",\"messages\":["
                        + messages + "],\"before\":null,\"compacted\":false,\"truncated\":false}")));
    }

    private void fact(String id, int status, String body) {
        page.route("**/api/admin/memory/facts/" + id, (Route route) -> {
            asked.add(id);
            route.fulfill(new Route.FulfillOptions().setStatus(status).setContentType("application/json").setBody(body));
        });
    }
}
