package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.Cookie;

import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** The owner downloads the archive and brings it back, in a real Chromium. */
@QuarkusTest
@WithPlaywright
class ImportBrowserTest {

    private static final String SOURCE = "import-browser-test";
    private static final String KEPT = "Example fact <img src=x onerror=document.title='broken'>";
    private static final String LATER = "Example fact <b>learned</b> after the export";

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    @Inject
    FactStore facts;

    @TempDir
    Path directory;

    private Page page;

    @BeforeEach
    void signIn() {
        store(KEPT);
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.navigate(base + "console/cognition");
    }

    @AfterEach
    void forget() {
        facts.purgeBySource(SOURCE);
    }

    @Test
    void whatIsMissingComesBackAfterTheOwnerSawIt() {
        Path archive = download();
        facts.purgeBySource(SOURCE);

        choose(archive);
        check();
        assertThat(result()).containsText("Nothing has changed yet");
        assertThat(page.locator("#import-report tr", new Page.LocatorOptions().setHasText("facts"))).containsText("1");
        assertFalse(isThere(KEPT), "a trial writes nothing");

        go("Import").click();
        assertThat(result()).containsText("Done.");
        assertTrue(isThere(KEPT));
        assertThat(go("Import")).hasCount(0);

        check();
        assertThat(result()).containsText("Everything in this archive is already here.");
    }

    @Test
    void aReplacementNamesWhatItRemovesAndWaitsForTheOwner() {
        Path archive = download();
        store(LATER);

        choose(archive);
        page.check("input[name=mode][value=replace]");
        check();
        page.locator("#import-report summary", new Page.LocatorOptions().setHasText("facts, removed: 1")).click();
        assertThat(page.locator("#import-report li", new Page.LocatorOptions().setHasText(LATER))).isVisible();

        go("Replace").click();
        assertThat(page.locator("#qk-confirm-body")).containsText("1 item is removed");
        page.click("#qk-confirm [value=cancel], #qk-confirm-cancel");
        assertTrue(isThere(LATER), "nothing goes before the owner agrees");

        go("Replace").click();
        page.click("#qk-confirm-ok");
        assertThat(result()).containsText("Done.");
        assertThat(page.locator("#import-report")).containsText("before-import-");
        assertFalse(isThere(LATER));
        assertTrue(isThere(KEPT));
        assertEquals("Qlawkus Console - Cognition", page.title());
    }

    @Test
    void anotherChoiceDropsTheTrial() {
        choose(download());
        page.check("input[name=mode][value=replace]");
        check();
        assertThat(result()).containsText("already here");

        page.check("#import-form input[value=conversations]");

        assertThat(page.locator("#import-report")).isHidden();
        assertThat(result()).isEmpty();
    }

    @Test
    void whatIsNotAnArchiveIsRefusedWithTheReason() throws IOException {
        choose(Files.writeString(directory.resolve("notes.zip"), "not a zip"));
        check();

        assertThat(page.locator("#import-result .result-err")).isVisible();
        assertThat(page.locator("#import-report")).isHidden();
    }

    @Test
    void anArchiveOverTheLimitIsNotSent() throws IOException {
        choose(Files.write(directory.resolve("large.zip"), new byte[10 * 1024 * 1024 + 1]));
        check();

        assertThat(result()).containsText("QUARKUS_HTTP_LIMITS_MAX_BODY_SIZE");
    }

    @Test
    void theConversationsAreInTheDownloadOnlyWhenAsked() throws IOException {
        assertFalse(parts(download()).contains("\"conversations\""));
        page.check("#export-form input[value=conversations]");
        assertTrue(parts(download()).contains("\"conversations\""));
    }

    @Test
    void anArchiveWithAPassphraseIsAskedForItAndComesBack() throws IOException {
        assertEquals("new-password", page.getAttribute("#export-form input[name=passphrase]", "autocomplete"));
        assertThat(page.locator("#import-form input[name=passphrase]")).isHidden();
        page.fill("#export-form input[name=passphrase]", "example passphrase");
        Path archive = download();
        facts.purgeBySource(SOURCE);
        assertTrue(new String(Files.readAllBytes(archive), StandardCharsets.ISO_8859_1).startsWith("age-encryption.org/v1\n"));

        choose(archive);
        assertThat(page.locator("#import-form input[name=passphrase]")).isVisible();
        check();
        assertThat(result()).containsText("This archive is encrypted");
        page.fill("#import-form input[name=passphrase]", "another passphrase");
        check();
        assertThat(result()).containsText("The passphrase is wrong");
        assertFalse(isThere(KEPT));

        page.fill("#import-form input[name=passphrase]", "example passphrase");
        check();
        assertThat(result()).containsText("Nothing has changed yet");
        go("Import").click();
        assertThat(result()).containsText("Done.");
        assertTrue(isThere(KEPT));

        choose(Files.writeString(directory.resolve("notes.zip"), "not a zip"));
        assertThat(page.locator("#import-form input[name=passphrase]")).isHidden();
        assertEquals("", page.inputValue("#import-form input[name=passphrase]"));
    }

    private static String parts(Path archive) throws IOException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            return new String(zip.getInputStream(zip.getEntry("manifest.json")).readAllBytes());
        }
    }

    private Path download() {
        return page.waitForDownload(() -> page.click("#export-form button")).path();
    }

    private void choose(Path archive) {
        page.setInputFiles("#import-form input[type=file]", archive);
    }

    private void check() {
        page.click("#import-form button");
    }

    private Locator go(String name) {
        return page.locator("#import-report button", new Page.LocatorOptions().setHasText(name));
    }

    private Locator result() {
        return page.locator("#import-result");
    }

    private void store(String text) {
        facts.store(text, Map.of("source", SOURCE, FactOrigin.KEY, "owner"));
    }

    private boolean isThere(String text) {
        return facts.listAll().stream().anyMatch(fact -> fact.text().equals(text));
    }
}
