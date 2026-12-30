package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.BoundingBox;
import com.microsoft.playwright.options.ColorScheme;
import com.microsoft.playwright.options.Cookie;

import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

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
    private final List<String> failedAssets = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void signIn() {
        String cookie = ConsoleAuth.login("qlawkus", "qlawkus-test");
        context.addCookies(List.of(new Cookie("quarkus-credential", cookie)
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.onRequest(request -> requests.add(request.url()));
        page.onResponse(response -> {
            if (response.status() >= 400 && response.url().contains("/_static/")) {
                failedAssets.add(response.status() + " " + response.url());
            }
        });
    }

    private void reply(String markdown) {
        StringBuilder body = new StringBuilder();
        for (String line : markdown.split("\n", -1)) {
            body.append("data: ").append(line).append('\n');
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

    private static final String VALID_DIAGRAM = "```mermaid\ngraph TD\n  A[Start] --> B[End]\n```";

    private static final String HOSTILE_DIAGRAM = String.join("\n",
            "```mermaid",
            "---",
            "config:",
            "  themeCSS: \"svg { background: url(http://evil.invalid/css.png) } @import url(http://evil.invalid/i.css);\"",
            "  fontFamily: \"x; background:url(http://evil.invalid/f.png)\"",
            "---",
            "%%{init: {\"themeCSS\": \".node{background:url(http://evil.invalid/d.png)}\", \"securityLevel\": \"loose\", "
                    + "\"htmlLabels\": true, \"flowchart\": {\"htmlLabels\": true}}}%%",
            "graph TD",
            "  A[\"<img src='http://evil.invalid/x.png' onerror='window.__pwned=1'>\"] --> B[\"<script>window.__pwned=2</script>\"]",
            "  click A href \"javascript:window.__pwned=3\"",
            "  click B call window.__pwned=4()",
            "  B --> C[\"<a href='javascript:window.__pwned=5'>x</a>\"]",
            "```");

    private void clickOnTheNode(int index) {
        BoundingBox box = page.locator(".msg-assistant .md .md-diagram .node").nth(index).boundingBox();
        assertNotNull(box, "the diagram node to click is on the page");
        page.mouse().move(box.x + box.width / 2, box.y + box.height / 2);
        page.mouse().click(box.x + box.width / 2, box.y + box.height / 2);
    }

    private static final String HOSTILE_STYLES = String.join("\n",
            "```mermaid",
            "graph TD",
            "  A --> B",
            "  style A fill:url(//evil.invalid/m.png)",
            "  classDef c cursor:url(//evil.invalid/c.png)",
            "  class B c",
            "  linkStyle 0 stroke:url(//evil.invalid/s.svg)",
            "```");

    private void assertNoFailedAsset() {
        assertTrue(failedAssets.isEmpty(), "assets that failed to load: " + failedAssets);
    }

    private boolean requestedMermaid() {
        synchronized (requests) {
            return requests.stream().anyMatch(url -> url.contains("/mermaid"));
        }
    }

    @Test
    void aClosedMermaidFenceRendersAsAnSvgDiagram() {
        reply(VALID_DIAGRAM);

        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);
        assertTrue(page.locator(".msg-assistant .md .md-diagram").innerText().contains("Start"));
        assertEquals(0, page.locator(".msg-assistant .md .md-diagram pre").count());
        assertNoRequestLeftTheConsole();
        assertNoFailedAsset();
    }

    @Test
    void mermaidIsLoadedOnlyWhenAReplyHoldsADiagram() {
        reply("Just **text**.");
        assertFalse(requestedMermaid(), "the chat page must not fetch mermaid for a plain reply");

        reply(VALID_DIAGRAM);
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);
        assertTrue(requestedMermaid());
    }

    @Test
    void aDiagramThatDoesNotParseFallsBackToItsCodeWithAnError() {
        reply("```mermaid\nthis is not a diagram at all\n```");

        assertThat(page.locator(".msg-assistant .md .md-diagram-error")).isVisible();
        assertEquals("this is not a diagram at all",
                page.locator(".msg-assistant .md .md-diagram pre code").innerText().trim());
        assertEquals(0, page.locator(".msg-assistant .md .md-diagram svg").count());
        assertEquals(0, page.locator("body > svg, body > [id^='dmermaid']").count());
    }

    @Test
    void aMermaidScriptThatFailsToLoadLeavesTheCodeBlockAndDoesNotFreezeThePage() {
        page.route("**/_static/mermaid/**", route -> route.abort());

        reply(VALID_DIAGRAM);
        page.waitForTimeout(1500);

        assertEquals(1, page.locator(".msg-assistant .md pre code").count());
        assertEquals(0, page.locator(".msg-assistant .md svg").count());
        assertEquals(2, page.evaluate("1 + 1"));
    }

    @Test
    void aFenceStillOpenWhileStreamingStaysCode() {
        reply("Intro\n\n```mermaid\ngraph TD\n  A --> B");
        page.waitForTimeout(1500);

        assertEquals(1, page.locator(".msg-assistant .md pre code").count());
        assertEquals(0, page.locator(".msg-assistant .md svg").count());
        assertFalse(requestedMermaid());
    }

    @Test
    void aMermaidClassOnRawHtmlIsNotRendered() {
        reply("<div class=\"mermaid\">graph TD\n  A --> B</div>");
        page.waitForTimeout(1500);

        assertEquals(0, page.locator(".msg-assistant .md svg").count());
        assertFalse(requestedMermaid());
    }

    @Test
    void aDiagramCannotChangeTheConfigOfTheEngine() {
        reply(VALID_DIAGRAM + "\n\n" + String.join("\n",
                "```mermaid",
                "---",
                "config:",
                "  secure: []",
                "  securityLevel: loose",
                "  theme: forest",
                "  look: handDrawn",
                "---",
                "%%{init: {\"fontFamily\": \"Other\", \"themeCSS\": \".node{opacity:0.1}\", "
                        + "\"themeVariables\": {\"primaryColor\": \"#123456\"}, \"flowchart\": {\"nodeSpacing\": 200}}}%%",
                "graph TD",
                "  A[Start] --> B[End]",
                "```"));
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(2);

        assertEquals(drawingWithoutItsId(0), drawingWithoutItsId(1));
    }

    private Object drawingWithoutItsId(int index) {
        return page.locator(".msg-assistant .md .md-diagram svg").nth(index)
                .evaluate("svg => svg.outerHTML.replaceAll(svg.id, 'id')");
    }

    @Test
    void aLinkInALabelPointsNowhereAndAnImageStaysText() {
        reply("```mermaid\n%%{init: {\"imageLabels\": true}}%%\ngraph TD\n  A[\"`[Open](https://evil.invalid/link)`\"]"
                + " --> B[\"`![Picture](https://evil.invalid/image.png)`\"]\n```");
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);
        page.waitForTimeout(500);

        assertEquals(0, page.locator(".msg-assistant .md .md-diagram a, .msg-assistant .md .md-diagram image").count());
        assertEquals(Boolean.FALSE, page.evaluate("Array.from(document.querySelectorAll('.md-diagram *'))"
                + ".some(e => Array.from(e.attributes).some(a => a.value.includes('evil.invalid')))"));
        assertNoRequestLeftTheConsole();
    }

    @Test
    void aClickDirectiveDoesNothing() {
        reply("```mermaid\ngraph TD\n  A[Open] --> B[Other]\n  click A href \"javascript:window.__pwned=9\"\n"
                + "  click B call window.__pwned=8()\n```");
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);

        clickOnTheNode(0);
        clickOnTheNode(1);

        assertEquals(Boolean.TRUE, page.evaluate("window.__pwned === undefined"));
        assertEquals(0, page.locator(".msg-assistant .md .md-diagram a").count());
        assertTrue(page.url().contains("/console/chat"), page.url());
    }

    @Test
    void aHostileDiagramStaysInertAndLoadsNothing() {
        reply(HOSTILE_DIAGRAM);
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);
        page.waitForTimeout(1500);

        assertEquals(Boolean.TRUE, page.evaluate("window.__pwned === undefined"));
        assertEquals(0, page.locator(".msg-assistant .md .md-diagram script, .msg-assistant .md .md-diagram img, "
                + ".msg-assistant .md .md-diagram foreignObject, .msg-assistant .md .md-diagram iframe, "
                + ".msg-assistant .md .md-diagram a[href^='javascript:']").count());
        String styles = (String) page
                .evaluate("Array.from(document.querySelectorAll('.md-diagram style')).map(s => s.textContent).join('')");
        assertFalse(styles.contains("evil.invalid"), "diagram CSS must not carry a URL from the model");
        clickOnTheNode(0);
        assertEquals(Boolean.TRUE, page.evaluate("window.__pwned === undefined"));
        assertNoRequestLeftTheConsole();
        assertNoFailedAsset();
    }

    @Test
    void aStyleStatementCannotCarryAUrlIntoTheDiagram() {
        reply(HOSTILE_STYLES);
        page.waitForTimeout(2000);

        assertEquals(Boolean.FALSE, page.evaluate(
                "Array.from(document.querySelectorAll('.md-diagram *')).some(e => (e.getAttribute('style') || '').includes('evil.invalid'))"));
        assertNoRequestLeftTheConsole();
    }

    @Test
    void theDiagramFollowsTheConsoleThemeAndReRendersWhenItChanges() {
        page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.DARK));
        reply(VALID_DIAGRAM);
        assertThat(page.locator(".msg-assistant .md .md-diagram")).hasAttribute("data-diagram-theme", "dark");

        page.evaluate("document.documentElement.setAttribute('data-theme', 'light')");
        assertThat(page.locator(".msg-assistant .md .md-diagram")).hasAttribute("data-diagram-theme", "light");
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);
    }

    @Test
    void theDiagramCacheIsBounded() {
        reply(VALID_DIAGRAM);
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);

        Object size = page.evaluate("async () => {"
                + "const c = document.createElement('div'); document.body.appendChild(c);"
                + "for (let i = 0; i < 70; i++) {"
                + "  QkMarkdown.render(c, '```mermaid\\ngraph TD\\n  A' + i + ' --> B\\n```');"
                + "  while (!c.querySelector('svg')) { await new Promise(r => setTimeout(r, 20)); }"
                + "}"
                + "return QkDiagrams.size(); }");

        assertTrue(((Number) size).intValue() <= 64, "cache holds " + size + " entries");
    }

    @Test
    void aRenderedDiagramSurvivesTheNextStreamedChunk() {
        reply(VALID_DIAGRAM + "\n\nAfter the diagram.");
        assertThat(page.locator(".msg-assistant .md .md-diagram svg")).hasCount(1);

        page.evaluate("QkMarkdown.render(document.querySelector('.msg-assistant .md'), "
                + "'```mermaid\\ngraph TD\\n  A[Start] --> B[End]\\n```\\n\\nAfter the diagram.\\n\\nMore text.')");

        assertEquals(1, page.locator(".msg-assistant .md .md-diagram svg").count(), "cached SVG is swapped in at once");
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
