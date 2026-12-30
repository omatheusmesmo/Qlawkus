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

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.Cookie;

import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.json.JsonMapper;

/** The owner searches a fact and forgets it without leaving the page, in a real Chromium. */
@QuarkusTest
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
        files.delete(WRONG);
        files.delete(RIGHT);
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
