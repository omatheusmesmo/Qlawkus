package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Cookie;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs the chat page in a real Chromium, because the Markdown is rendered by JavaScript (marked, then
 * DOMPurify) and an HTTP test cannot see it. The agent's reply is faked at the network layer so no model
 * is needed; everything else, the page, its scripts and the renderer, is the real console.
 */
@QuarkusTest
@WithPlaywright
class ChatMarkdownBrowserTest {

    private static final String HOSTILE = String.join("\n",
            "Before",
            "",
            "<img src=\"http://evil.invalid/pixel.png\" onerror=\"window.__pwned = 1\">",
            "",
            "<script>window.__pwned = 2</script>",
            "",
            "<iframe src=\"http://evil.invalid/frame\"></iframe>",
            "",
            "<form action=\"http://evil.invalid/post\"><input name=\"secret\"><button>Go</button></form>",
            "",
            "<picture><source srcset=\"http://evil.invalid/a.png\"><img src=\"http://evil.invalid/b.png\"></picture>",
            "",
            "<svg><image href=\"http://evil.invalid/c.png\"></image></svg>",
            "",
            "<div style=\"background:url(http://evil.invalid/d.png)\" onclick=\"window.__pwned = 3\">styled</div>",
            "",
            "[click me](javascript:window.__pwned=4)",
            "",
            "[data link](data:text/html,<script>window.__pwned=5</script>)",
            "",
            "![remote](http://evil.invalid/e.png)",
            "",
            "After");

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    private Page page;
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void signIn() {
        String cookie = ConsoleAuth.login("qlawkus", "qlawkus-test");
        context.addCookies(List.of(new Cookie("quarkus-credential", cookie)
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.onRequest(request -> requests.add(request.url()));
    }

    private void reply(String markdown) {
        StringBuilder body = new StringBuilder();
        for (String line : markdown.split("\n", -1)) {
            body.append("data:").append(line).append('\n');
        }
        body.append('\n').append("event: done\ndata: {}\n\n");
        page.route("**/api/chat", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200)
                .setContentType("text/event-stream")
                .setBody(body.toString())));
        page.navigate(base + "console/chat");
        page.fill("#chat-input", "hello");
        page.click("#chat-send");
        page.waitForSelector(".msg-assistant .md");
    }

    @Test
    void rendersAGfmTable() {
        reply("| name | size |\n| --- | --- |\n| alpha | 1 |\n| beta | 2 |");

        assertEquals(2, page.locator(".msg-assistant .md table thead th").count());
        assertEquals(2, page.locator(".msg-assistant .md table tbody tr").count());
        assertEquals("beta", page.locator(".msg-assistant .md table tbody tr:nth-child(2) td:first-child").innerText());
    }

    @Test
    void rendersACodeBlockWithACopyButtonThatCopiesTheCode() {
        context.grantPermissions(List.of("clipboard-read", "clipboard-write"));
        reply("```java\nint x = 1;\n```");

        assertEquals("int x = 1;", page.locator(".msg-assistant .md pre code").innerText().trim());
        page.click(".msg-assistant .md .code-copy");
        assertThat(page.locator(".msg-assistant .md .code-copy")).hasText("Copied");
        assertEquals("int x = 1;", ((String) page.evaluate("navigator.clipboard.readText()")).trim());
    }

    @Test
    void rendersEmphasisListsHeadingsAndQuotes() {
        reply("# Title\n\n**bold** and *italic* and `code`\n\n- one\n- two\n\n> quoted");

        assertEquals("Title", page.locator(".msg-assistant .md h1").innerText());
        assertEquals("bold", page.locator(".msg-assistant .md strong").innerText());
        assertEquals("italic", page.locator(".msg-assistant .md em").innerText());
        assertEquals(2, page.locator(".msg-assistant .md ul li").count());
        assertEquals(1, page.locator(".msg-assistant .md blockquote").count());
    }

    @Test
    void linksOpenSafelyInANewTab() {
        reply("[docs](https://example.org/docs) and [mail](mailto:someone@example.org)");

        var link = page.locator(".msg-assistant .md a[href^='https://example.org']");
        assertEquals("noopener noreferrer nofollow", link.getAttribute("rel"));
        assertEquals("_blank", link.getAttribute("target"));
        assertEquals(1, page.locator(".msg-assistant .md a[href^='mailto:']").count());
    }

    @Test
    void aRemoteImageBecomesALinkAndLoadsNothing() {
        reply("![diagram](http://evil.invalid/e.png)");

        var link = page.locator(".msg-assistant .md a");
        assertEquals("[image: evil.invalid]", link.innerText());
        assertEquals(0, page.locator(".msg-assistant .md img").count());
        assertNoRequestLeftTheConsole();
    }

    @Test
    void aSmallDataImageIsShownAndAnOversizedOneIsNot() {
        String pixel = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
        String huge = "data:image/png;base64," + "A".repeat(300_000);
        reply("![small](" + pixel + ")\n\n![huge](" + huge + ")");

        assertEquals(1, page.locator(".msg-assistant .md img").count());
        assertEquals(pixel, page.locator(".msg-assistant .md img").getAttribute("src"));
    }

    @Test
    void anImageServedByTheConsoleIsShownAndAProtocolRelativeOneIsNot() {
        reply("![logo](/console/favicon.svg)\n\n![sneaky](//evil.invalid/f.png)");

        assertEquals(1, page.locator(".msg-assistant .md img").count());
        assertEquals("/console/favicon.svg", page.locator(".msg-assistant .md img").getAttribute("src"));
        assertNoRequestLeftTheConsole();
    }

    @Test
    void aHostileReplyStaysInertAndLoadsNothing() {
        reply(HOSTILE);

        assertEquals("Before", page.locator(".msg-assistant .md p").first().innerText());
        assertTrue(page.locator(".msg-assistant .md").innerText().contains("After"));
        assertEquals(Boolean.TRUE, page.evaluate("window.__pwned === undefined"));
        assertEquals(0, page.locator(".msg-assistant .md script, .msg-assistant .md iframe, .msg-assistant .md form, "
                + ".msg-assistant .md input, .msg-assistant .md button:not(.code-copy), .msg-assistant .md svg, "
                + ".msg-assistant .md picture, .msg-assistant .md source").count());
        assertEquals(0, page.locator(".msg-assistant .md [onerror], .msg-assistant .md [onclick], "
                + ".msg-assistant .md [style]").count());
        assertEquals(0, page.locator(".msg-assistant .md a[href^='javascript:'], .msg-assistant .md a[href^='data:']").count());
        assertFalse(page.locator(".msg-assistant .md img").count() > 0, "a remote image must not stay an img");
        assertNoRequestLeftTheConsole();
    }

    @Test
    void anOpenCodeFenceWhileStreamingStillRendersAsCode() {
        reply("Here:\n\n```python\nprint(1)");

        assertEquals("print(1)", page.locator(".msg-assistant .md pre code").innerText().trim());
    }

    @Test
    void theUsersOwnMessageIsNeverParsedAsMarkdown() {
        reply("ok");
        page.fill("#chat-input", "<b>mine</b> **not bold**");
        page.click("#chat-send");
        page.waitForSelector(".msg-user >> text=not bold");

        assertEquals(0, page.locator(".msg-user b, .msg-user strong").count());
    }

    private void assertNoRequestLeftTheConsole() {
        String origin = base.getProtocol() + "://" + base.getAuthority();
        List<String> foreign = new ArrayList<>();
        synchronized (requests) {
            for (String url : requests) {
                if (!url.startsWith(origin) && !url.startsWith("data:") && !url.startsWith("about:")) {
                    foreign.add(url);
                }
            }
        }
        assertTrue(foreign.isEmpty(), "requests that left the console: " + foreign);
    }
}
