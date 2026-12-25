package dev.omatheusmesmo.qlawkus.it.consolevoice;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Cookie;

import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Voice is a full-screen layer on the chat page. The server side of the socket is replaced at the network
 * layer, so each case controls what the agent "says" and sees exactly which messages the layer sends: the
 * layer opens as a modal dialog, Escape has one owner (it interrupts a reply in progress, and closes the
 * layer when nothing is going on), closing ends the voice session, and the chat log picks up the spoken turns.
 */
@QuarkusTest
@WithPlaywright
class VoiceLayerBrowserTest {

    private static final String READY = "{\"type\":\"ready\",\"turn\":0,\"speechBuffered\":true,\"speech\":\"scripted\","
            + "\"languages\":[],\"language\":\"auto\",\"maxSessionSeconds\":600,\"maxTextChars\":2000}";

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    private Page page;
    private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger connections = new AtomicInteger();

    @BeforeEach
    void signIn() throws Exception {
        String cookie = VoiceClient.session(base.toURI(), VoiceTestSupport.USER, VoiceTestSupport.PASSWORD);
        context.addCookies(List.of(new Cookie("quarkus-credential", cookie.substring(cookie.indexOf('=') + 1))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.routeWebSocket("**/console/voice/ws**", route -> {
            connections.incrementAndGet();
            route.send(READY);
            route.onMessage(frame -> sent.add(frame.text()));
        });
    }

    private void waitFor(BooleanSupplier condition) {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            page.waitForTimeout(50);
        }
        assertTrue(condition.getAsBoolean(), "condition not met, sent=" + sent);
    }

    private boolean sentType(String type) {
        synchronized (sent) {
            return sent.stream().anyMatch(message -> message.contains("\"type\":\"" + type + "\""));
        }
    }

    private void openLayer() {
        page.navigate(base + "console/chat");
        page.click("#chat-voice");
        assertThat(page.locator("#voice-layer")).isVisible();
    }

    private void startTextSession() {
        page.click("#voice-toggle");
        waitFor(() -> connections.get() > 0);
        assertThat(page.locator("#voice-text")).isEnabled();
    }

    @Test
    void theVoiceButtonOpensAModalLayerWithTheControls() {
        openLayer();

        assertThat(page.locator("#voice-toggle")).isVisible();
        assertEquals(Boolean.TRUE, page.evaluate("document.getElementById('voice-layer').matches(':modal')"));
    }

    @Test
    void theModeParameterOpensTheLayerDirectly() {
        page.navigate(base + "console/chat?mode=voice");

        assertThat(page.locator("#voice-layer")).isVisible();
        assertThat(page.locator("#voice-toggle")).isVisible();
    }

    @Test
    void theOldVoiceUrlLandsOnTheLayer() {
        page.navigate(base + "console/voice");

        assertTrue(page.url().contains("/console/chat"), page.url());
        assertThat(page.locator("#voice-layer")).isVisible();
    }

    @Test
    void escapeClosesTheLayerWhenIdle() {
        openLayer();

        page.keyboard().press("Escape");

        assertThat(page.locator("#voice-layer")).not().isVisible();
    }

    @Test
    void theCloseButtonClosesTheLayer() {
        openLayer();

        page.click("#voice-layer-close");

        assertThat(page.locator("#voice-layer")).not().isVisible();
    }

    @Test
    void escapeInterruptsAReplyInProgressAndASecondOneClosesTheLayer() {
        openLayer();
        startTextSession();
        page.fill("#voice-text", "hello");
        page.click("#voice-send");
        waitFor(() -> sentType("text"));

        page.keyboard().press("Escape");

        waitFor(() -> sentType("interrupt"));
        assertThat(page.locator("#voice-layer")).isVisible();

        page.keyboard().press("Escape");

        assertThat(page.locator("#voice-layer")).not().isVisible();
        waitFor(() -> sentType("stop"));
    }

    @Test
    void closingTheLayerEndsTheVoiceSession() {
        openLayer();
        startTextSession();

        page.click("#voice-layer-close");

        waitFor(() -> sentType("stop"));
    }

    @Test
    void openingTheLayerStopsAChatTurnInProgress() {
        page.route("**/api/chat", route -> {
        });
        page.navigate(base + "console/chat");
        page.fill("#chat-input", "hello");
        page.click("#chat-send");
        assertThat(page.locator("#chat-send")).hasText("Stop");

        page.click("#chat-voice");

        assertThat(page.locator("#voice-layer")).isVisible();
        assertThat(page.locator("#chat-send")).hasText("Send");
    }

    @Test
    void theChatLogShowsTheSpokenTurnsOnceAfterTheLayerCloses() {
        List<String> pages = Collections.synchronizedList(new ArrayList<>(List.of(
                "{\"sessionId\":\"s\",\"messages\":[],\"before\":null,\"compacted\":false,\"truncated\":false}")));
        page.route("**/api/sessions/*/messages*", route -> {
            String body = pages.size() > 1 ? pages.get(1) : pages.get(0);
            route.fulfill(new Route.FulfillOptions().setStatus(200)
                    .setContentType("application/json").setBody(body));
        });
        openLayer();
        pages.add("{\"sessionId\":\"s\",\"messages\":[{\"role\":\"user\",\"text\":\"spoken question\"},"
                + "{\"role\":\"assistant\",\"text\":\"spoken answer\"}],\"before\":null,"
                + "\"compacted\":false,\"truncated\":false}");

        page.click("#voice-layer-close");

        assertThat(page.locator(".msg-user .bubble")).hasCount(1);
        assertThat(page.locator(".msg-user .bubble")).hasText("spoken question");

        page.click("#chat-voice");
        page.click("#voice-layer-close");

        assertThat(page.locator(".msg-user .bubble")).hasCount(1);
        assertThat(page.locator("#chat-load-earlier")).hasCount(0);
    }
}
