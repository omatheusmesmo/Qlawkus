package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.BoundingBox;
import com.microsoft.playwright.options.Cookie;

import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** The message box and its round button: an arrow that sends, a square that stops, and off when there is nothing to send. */
@QuarkusTest
@WithPlaywright
class ChatComposerBrowserTest {

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    private Page page;
    private Locator send;

    @BeforeEach
    void openChat() {
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.route("**/api/sessions/*/messages*", (Route route) -> route.fulfill(new Route.FulfillOptions()
                .setStatus(200).setContentType("application/json").setBody("{\"messages\":[],\"before\":null}")));
        page.navigate(base + "console/chat");
        send = page.locator("#chat-send");
    }

    @Test
    void theButtonIsOffUntilThereIsSomethingToSend() {
        assertThat(send).isDisabled();

        page.fill("#chat-input", "   ");
        assertThat(send).isDisabled();

        page.fill("#chat-input", "a question");
        assertThat(send).isEnabled();

        page.fill("#chat-input", "");
        assertThat(send).isDisabled();
    }

    @Test
    void whileAReplyRunsTheArrowBecomesAStopSquareWithItsName() {
        assertThat(send.locator(".chat-send-arrow")).isVisible();
        assertThat(send.locator(".chat-send-stop")).isHidden();
        AtomicReference<Route> held = new AtomicReference<>();
        page.route("**/api/chat", held::set);

        page.fill("#chat-input", "a question");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true)).click();

        assertThat(page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Stop").setExact(true))).isEnabled();
        assertThat(send.locator(".chat-send-stop")).isVisible();
        assertThat(send.locator(".chat-send-arrow")).isHidden();

        page.waitForCondition(() -> held.get() != null);
        held.get().fulfill(new Route.FulfillOptions().setStatus(200).setContentType("text/event-stream")
                .setBody("data:the answer\n\nevent: done\ndata: {\"toolCalls\":0}\n\n"));

        assertThat(send).hasText("Send");
        assertThat(send).isDisabled();
    }

    @Test
    void theButtonIsRoundInsideTheMessageBoxAndBigEnoughToTouch() {
        page.setViewportSize(320, 640);

        BoundingBox button = send.boundingBox();
        BoundingBox composer = page.locator(".chat-compose").boundingBox();

        assertEquals(44, button.width, 0.5);
        assertEquals(44, button.height, 0.5);
        assertTrue(button.x + button.width <= composer.x + composer.width, "it stays inside the box");
        assertTrue(button.y + button.height <= composer.y + composer.height, "it stays inside the box");
        assertEquals(0, page.evaluate("Math.max(0, document.documentElement.scrollWidth - innerWidth)"));
    }
}
