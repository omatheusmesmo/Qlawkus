package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import java.net.URL;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.Cookie;

import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** The owner changes a shipped role and takes the shipped one back, in a real Chromium. */
@QuarkusTest
@WithPlaywright
class SpecialistsBrowserTest {

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    private Page page;

    @BeforeEach
    void signIn() {
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
    }

    @Test
    void aShippedRoleIsDisabledThenRestored() {
        page.navigate(base + "console/specialists");
        Locator card = page.locator(".spec-card", new Page.LocatorOptions().setHasText("fixture-review"));
        Locator remove = page.locator("#specialist-remove");
        assertThat(card.locator(".chip:text-is('Shipped')")).isVisible();

        card.locator("button:text-is('Edit')").click();
        assertThat(remove).isHidden();
        assertThat(page.locator("#specialist-description")).hasValue("Finds claims a text makes without evidence");
        page.uncheck("#specialist-enabled");
        page.click("#specialist-save");

        assertThat(card.locator(".pill")).hasText("Disabled");
        assertThat(card.locator(".chip:text-is('Shipped, changed by you')")).isVisible();
        assertThat(remove).hasText("Restore shipped role");

        remove.click();
        assertThat(page.locator("#qk-confirm-target")).hasText("fixture-review");
        page.click("#qk-confirm-ok");

        assertThat(card.locator(".pill")).hasText("Enabled");
        assertThat(card.locator(".chip:text-is('Shipped')")).isVisible();
    }

    @Test
    void theLibraryShowsWhatARoleIsForAndTurnsItOffAndOnWithOneClick() {
        page.navigate(base + "console/specialists");
        Locator library = page.locator("#specialist-library");
        Locator card = library.locator(".spec-card", new Locator.LocatorOptions().setHasText("fixture-review"));
        assertThat(library.locator("h3:text-is('Writing')")).isVisible();
        assertThat(card.locator(".spec-card-score"))
                .hasText("9 of 10 test answers right with maker/model on 2027-01-02");

        card.locator("button:text-is('Disable')").click();
        assertThat(card.locator(".pill")).hasText("Disabled");
        card.locator("button:text-is('Enable')").click();

        assertThat(card.locator(".pill")).hasText("Enabled");
        assertThat(card.locator(".chip:text-is('Shipped')")).isVisible();
    }

    @Test
    void aCopyOfARoleBelongsToTheOwner() {
        page.navigate(base + "console/specialists");
        page.locator("#specialist-library").locator("button[aria-label='Copy fixture-review']").click();
        assertThat(page.locator("#specialist-id")).hasValue("fixture-review-copy");
        page.click("#specialist-save");

        Locator copy = page.locator("#specialist-catalog .spec-card",
                new Page.LocatorOptions().setHasText("fixture-review-copy"));
        assertThat(copy.locator(".spec-card-title")).hasText("Finds claims a text makes without evidence");
        assertThat(copy.locator("button:text-is('Copy')")).hasCount(0);

        page.click("#specialist-remove");
        page.click("#qk-confirm-ok");
        assertThat(copy).hasCount(0);
    }

    @Test
    void aRoleShippedOffShowsItsNoticeUntilTheOwnerTurnsItOn() {
        page.navigate(base + "console/specialists");
        Locator card = page.locator("#specialist-library .spec-card",
                new Page.LocatorOptions().setHasText("finance-statement-reviewer"));
        assertThat(card.locator(".pill")).hasText("Disabled");
        assertThat(card.locator(".chip:text-is('Off until you turn it on')")).isVisible();

        card.locator("button:text-is('Enable')").click();
        assertThat(card.locator(".pill")).hasText("Enabled");
        assertThat(card.locator(".chip:text-is('Off until you turn it on')")).hasCount(0);

        card.locator("button:text-is('Disable')").click();
        assertThat(card.locator(".pill")).hasText("Disabled");
        assertThat(card.locator(".chip:text-is('Off until you turn it on')")).isVisible();
    }
}
