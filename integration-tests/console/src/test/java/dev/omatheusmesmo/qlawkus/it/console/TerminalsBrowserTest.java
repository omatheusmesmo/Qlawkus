package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import java.net.URL;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Cookie;

import dev.omatheusmesmo.qlawkus.tool.shell.PtySessionManager;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** Watching a terminal of the agent from the Activity page. */
@QuarkusTest
@WithPlaywright
class TerminalsBrowserTest {

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    @Inject
    PtySessionManager terminals;

    private Page page;
    private String sessionId;

    @BeforeEach
    void openActivityWithATerminal() throws Exception {
        sessionId = terminals.startSession("echo example-output; sleep 60", null, null);
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
    }

    @AfterEach
    void closeTheTerminal() {
        terminals.closeSession(sessionId);
    }

    @Test
    void watchShowsTheOutputAndCloseHidesIt() {
        Locator screen = watch();

        assertThat(screen).containsText("example-output");
        assertThat(page.locator("#terminal-viewer-state")).hasText("running");

        page.locator("#terminal-viewer-close").click();
        assertThat(page.locator("#terminal-viewer")).isHidden();
    }

    @Test
    void aStreamThatReconnectsDoesNotRepeatTheOutput() {
        AtomicInteger streams = new AtomicInteger();
        page.route("**/api/admin/terminals/*/stream*", (Route route) -> {
            streams.incrementAndGet();
            route.fulfill(new Route.FulfillOptions().setStatus(200).setContentType("text/event-stream")
                    .setBody("retry: 50\nevent: output\ndata: {\"lines\":[\"only-once\"],\"nextOffset\":1}\n\n"));
        });

        Locator screen = watch();
        page.waitForCondition(() -> streams.get() > 3);

        assertThat(screen.getByText("only-once")).hasCount(1);
    }

    private Locator watch() {
        page.navigate(base + "console/activity");
        page.locator("[data-watch-terminal='" + sessionId + "']").click();
        return page.locator("#terminal-screen .xterm-rows");
    }
}
