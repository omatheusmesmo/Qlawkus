package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.Cookie;

import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import tools.jackson.databind.json.JsonMapper;

/** The owner searches a fact, corrects it or forgets it without leaving the page, in a real Chromium. */
@QuarkusTest
@ConnectWireMock
@WithPlaywright
class MemoryFactsBrowserTest {

    private static final String WRONG = "browser-wrong";
    private static final String RIGHT = "browser-right";

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    @ConfigProperty(name = "qlawkus.agent.facts.root")
    String factsRoot;

    WireMock wiremock;

    private MarkdownFactFiles files;
    private Page page;

    @BeforeEach
    void signIn() {
        files = new MarkdownFactFiles(Path.of(factsRoot), JsonMapper.builder().build());
        files.write(WRONG, "The owner lives in Atlantis", Map.of("source", "remember-tool", "origin", "inferred"));
        files.write(RIGHT, "The owner likes hiking", Map.of("source", "remember-tool", "origin", "owner"));
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
    }

    @AfterEach
    void removeFacts() {
        files.loadAll().stream().filter(fact -> fact.content().startsWith("The owner"))
                .forEach(fact -> files.delete(fact.id()));
        CircuitBreakerMaintenance.get().resetAll();
    }

    @Test
    void aWrongFactIsCorrectedInItsCard() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        page.navigate(base + "console/memory?text=atlantis");

        openCorrection().fill("The owner lives in Lisbon, not Atlantis");
        page.locator(".mem-edit button:text-is('Save')").click();

        Locator card = page.locator(".mem-card");
        assertThat(card.locator(".mem-text")).hasText("The owner lives in Lisbon, not Atlantis");
        assertThat(card.locator(".chip-origin")).hasText("owner");
        assertThat(page).hasURL(Pattern.compile("text=atlantis"));
        assertFalse(files.exists(WRONG));
    }

    @Test
    void aCorrectionThatFailsKeepsWhatWasTypedAndSaysWhy() {
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.badRequest()));
        page.navigate(base + "console/memory?text=atlantis");

        Locator text = openCorrection();
        text.fill("The owner likes hiking");
        page.locator(".mem-edit button:text-is('Save')").click();
        assertThat(page.locator(".mem-edit [role=alert]")).hasText("Another fact says this already");
        assertThat(text).hasAttribute("aria-invalid", "true");

        text.fill("The owner lives in Lisbon");
        page.locator(".mem-edit button:text-is('Save')").click();
        assertThat(page.locator(".mem-edit [role=alert]")).containsText("The fact was not changed");
        assertThat(text).hasValue("The owner lives in Lisbon");
        assertTrue(files.exists(WRONG));
    }

    private Locator openCorrection() {
        page.locator(".mem-edit summary").click();
        return page.locator(".mem-edit textarea");
    }

    @Test
    void aWrongFactIsFoundByAWordAndForgotten() {
        page.navigate(base + "console/memory");
        Locator wrong = page.locator(".mem-card", new Page.LocatorOptions().setHasText("Atlantis"));
        Locator right = page.locator(".mem-card", new Page.LocatorOptions().setHasText("hiking"));
        assertThat(right).hasCount(1);

        page.locator("#mem-text").pressSequentially("atlantis");
        assertThat(right).hasCount(0);
        assertThat(wrong).hasCount(1);
        assertThat(page).hasURL(Pattern.compile("text=atlantis"));

        wrong.locator("button:text-is('Forget')").click();
        assertThat(page.locator("#qk-confirm-target")).hasText("The owner lives in Atlantis");
        assertTrue(files.exists(WRONG), "nothing is deleted before the owner confirms");
        page.click("#qk-confirm-ok");

        assertThat(wrong).hasCount(0);
        assertThat(page.locator("#mem-text")).hasValue("atlantis");
        assertFalse(files.exists(WRONG));
        assertTrue(files.exists(RIGHT));
    }
}
