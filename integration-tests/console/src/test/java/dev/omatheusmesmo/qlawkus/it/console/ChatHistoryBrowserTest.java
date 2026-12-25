package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Cookie;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The chat page shows the session's earlier messages when it opens. Most tests fake the messages endpoint at
 * the network layer so each case (paging, a hostile stored reply, a race with a live turn) is exact; one test
 * seeds the real working memory and reads it back through the real endpoint, so the page and the API agree.
 */
@QuarkusTest
@WithPlaywright
class ChatHistoryBrowserTest {

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    @Inject
    WorkingMemoryStore store;

    private Page page;
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private String storedSessionId;

    @BeforeEach
    void signIn() {
        String cookie = ConsoleAuth.login("qlawkus", "qlawkus-test");
        context.addCookies(List.of(new Cookie("quarkus-credential", cookie)
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.onRequest(request -> requests.add(request.url()));
    }

    @AfterEach
    void leaveTheSessionEmpty() {
        if (storedSessionId != null) {
            store.deleteMessages(storedSessionId);
        }
    }

    private static String json(String before, boolean compacted, boolean truncated, String... messages) {
        return "{\"sessionId\":\"s\",\"messages\":[" + String.join(",", messages) + "],\"before\":" + before
                + ",\"compacted\":" + compacted + ",\"truncated\":" + truncated + "}";
    }

    private static String message(String role, String text) {
        return "{\"role\":\"" + role + "\",\"text\":\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n") + "\"}";
    }

    private void history(String body) {
        page.route("**/api/sessions/*/messages*", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("application/json").setBody(body)));
    }

    private void open() {
        page.navigate(base + "console/chat");
    }

    private void fakeReply(String text) {
        page.route("**/api/chat", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("text/event-stream")
                .setBody("data:" + text + "\n\nevent: done\ndata: {}\n\n")));
    }

    @Test
    void theEarlierMessagesAreShownWhenThePageOpens() {
        history(json("null", false, false,
                message("user", "What is in the table?"),
                message("assistant", "| a | b |\n| --- | --- |\n| 1 | 2 |"),
                message("user", "Thanks")));
        open();

        assertThat(page.locator(".msg-user")).hasCount(2);
        assertEquals("What is in the table?", page.locator(".msg-user .bubble").first().innerText());
        assertThat(page.locator(".msg-assistant .md table")).hasCount(1);
        assertEquals(0, page.locator("#chat-empty").count());
    }

    @Test
    void anEmptyHistoryKeepsTheStartHint() {
        history(json("null", false, false));
        open();
        page.waitForTimeout(800);

        assertThat(page.locator("#chat-empty")).isVisible();
        assertEquals(0, page.locator(".msg").count());
    }

    @Test
    void aFailingHistoryRequestIsSilent() {
        page.route("**/api/sessions/*/messages*", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(404).setContentType("application/json").setBody("{\"error\":\"x\"}")));
        open();
        page.waitForTimeout(800);

        assertThat(page.locator("#chat-empty")).isVisible();
        assertThat(page.locator("#chat-error")).isHidden();
    }

    @Test
    void olderMessagesLoadOnDemandAboveTheNewerOnes() {
        List<String> queries = Collections.synchronizedList(new ArrayList<>());
        page.route("**/api/sessions/*/messages*", (Route route) -> {
            String url = route.request().url();
            queries.add(url);
            String body = url.contains("before=2")
                    ? json("null", false, false, message("user", "first question"), message("assistant", "first answer"))
                    : json("2", false, false, message("user", "second question"), message("assistant", "second answer"));
            route.fulfill(new Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(body));
        });
        open();
        assertThat(page.locator(".msg")).hasCount(2);

        page.click("#chat-load-earlier");

        assertThat(page.locator(".msg")).hasCount(4);
        assertEquals(List.of("first question", "first answer", "second question", "second answer"),
                page.locator(".msg .bubble").allInnerTexts().stream().map(String::strip).toList());
        assertEquals(0, page.locator("#chat-load-earlier").count());
        assertTrue(queries.stream().anyMatch(url -> url.contains("before=2")), queries.toString());
    }

    @Test
    void aSummarizedOrTrimmedStartIsSaidSo() {
        history(json("null", true, true, message("user", "a question"), message("assistant", "an answer")));
        open();

        assertThat(page.locator("#chat-history-note")).isVisible();
        String note = page.locator("#chat-history-note").innerText().toLowerCase();
        assertTrue(note.contains("summar") && note.contains("dropped"), note);
    }

    @Test
    void aStoredHostileReplyStaysInert() {
        history(json("null", false, false,
                message("user", "hi"),
                message("assistant", "<img src=\"http://evil.invalid/p.png\" onerror=\"window.__pwned=1\">\n\n"
                        + "<script>window.__pwned=2</script>\n\n![x](http://evil.invalid/q.png)\n\nafter")));
        open();
        assertThat(page.locator(".msg-assistant .md")).containsText("after");

        assertEquals(Boolean.TRUE, page.evaluate("window.__pwned === undefined"));
        assertFalse(requests.stream().anyMatch(url -> url.contains("evil.invalid")), requests.toString());
    }

    @Test
    void aLiveTurnIsAppendedAfterTheHistory() {
        history(json("null", false, false, message("user", "old question"), message("assistant", "old answer")));
        fakeReply("new answer");
        open();
        assertThat(page.locator(".msg")).hasCount(2);

        page.fill("#chat-input", "new question");
        page.click("#chat-send");
        assertThat(page.locator(".msg")).hasCount(4);

        assertEquals(List.of("old question", "old answer", "new question", "new answer"),
                page.locator(".msg .bubble").allInnerTexts().stream()
                        .map(text -> text.replace("Copy", "").strip()).toList());
    }

    @Test
    void aTurnSentBeforeTheHistoryArrivesIsNotShownTwice() {
        AtomicReference<Route> held = new AtomicReference<>();
        page.route("**/api/sessions/*/messages*", held::set);
        fakeReply("the answer");
        open();
        page.fill("#chat-input", "the question");
        page.click("#chat-send");
        assertThat(page.locator(".msg-assistant .md")).containsText("the answer");
        page.waitForCondition(() -> held.get() != null);

        held.get().fulfill(new Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setBody(json("null", false, false, message("user", "earlier"), message("assistant", "earlier answer"),
                        message("user", "the question"))));

        assertThat(page.locator(".msg")).hasCount(4);
        assertEquals(1, page.locator(".msg-user .bubble:text-is('the question')").count());
    }

    @Test
    void theHistoryIsNotAnnouncedByTheLiveRegion() {
        history(json("null", false, false, message("user", "q"), message("assistant", "a")));
        open();
        assertThat(page.locator(".msg")).hasCount(2);

        assertEquals("off", page.locator("#chat-history").getAttribute("aria-live"));
    }

    @Test
    void whatWorkingMemoryHoldsComesBackThroughTheRealEndpoint() {
        open();
        storedSessionId = page.locator("#chat-form").getAttribute("data-session-id");
        store.updateMessages(storedSessionId, List.of(
                UserMessage.from("stored question"), AiMessage.from("stored **answer**")));

        page.reload();

        assertThat(page.locator(".msg-user .bubble").first()).hasText("stored question");
        assertThat(page.locator(".msg-assistant .md strong")).hasText("answer");
    }
}
