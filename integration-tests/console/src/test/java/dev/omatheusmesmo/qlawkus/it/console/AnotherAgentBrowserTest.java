package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.Cookie;

import dev.omatheusmesmo.qlawkus.cognition.Soul;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSoulStore;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** The owner sees what another agent left and picks from it, in a real Chromium. */
@QuarkusTest
@WithPlaywright
class AnotherAgentBrowserTest {

    private static final String SOURCE = "import";
    private static final String SKILL = "brought-digest";
    private static final String HOSTILE = "Likes <img src=x onerror=document.title='broken'>";
    private static final String PERSONA = "# Soul\n\nYou are a patient cat.\n\nYou never hurry.";

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    @Inject
    FactStore facts;

    @Inject
    SkillStore skills;

    @Inject
    SoulStore souls;

    @TempDir
    Path directory;

    private Page page;
    private Soul before;

    @BeforeEach
    void signIn() {
        before = souls.load();
        souls.save(MarkdownSoulStore.initial());
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
        page.navigate(base + "console/cognition");
        page.click("text=Bring its memory, skills and persona");
    }

    @AfterEach
    void forget() {
        facts.purgeBySource(SOURCE);
        skills.delete(SKILL);
        souls.save(before);
    }

    @Test
    void nothingIsPickedForTheOwnerAndOnlyWhatIsPickedComesIn() throws IOException {
        look(archive());

        assertThat(result()).containsText("Nothing has changed yet");
        assertThat(go()).isDisabled();
        assertThat(page.locator("#other-found input:checked")).hasCount(0);
        assertThat(row("onerror")).containsText("agent/MEMORY.md, line 1");
        assertThat(row(SKILL)).containsText("Scripts: run.sh");
        assertEquals(PERSONA, page.locator(".other-persona").textContent(), "the persona is shown whole");
        page.click("text=Cannot come in: 1");
        assertThat(page.locator("#other-notes")).containsText("agent/MEMORY.md line 3");
        page.click("text=Not read: 1");
        assertThat(page.locator("#other-notes")).containsText("agent/settings.json");
        assertEquals(List.of(), stored());

        row("onerror").locator("input").check();
        row(SKILL).locator("input").check();
        assertThat(page.locator("#other-count")).hasText("2 picked.");
        go().click();

        assertThat(result()).containsText("Done. 1 fact remembered. 1 skill waits for you.");
        assertEquals(List.of(HOSTILE), stored());
        assertEquals(SkillState.PROPOSED, skills.inventory().stream().filter(skill -> skill.name().equals(SKILL)).findFirst()
                .orElseThrow().state());
        assertEquals(MarkdownSoulStore.initial().coreIdentity, souls.load().coreIdentity);
        assertThat(row("onerror").locator("input")).isDisabled();
        assertThat(row("onerror")).containsText("Already here");
        assertThat(go()).isDisabled();
        assertEquals("Qlawkus Console - Bring another agent", page.title());
    }

    @Test
    void aWholePartIsPickedAtOnceAndLetGoAgain() throws IOException {
        look(archive());
        Locator all = page.locator("[data-part=items] [data-pick-all]");

        all.click();
        assertThat(page.locator("#other-count")).hasText("2 picked.");
        assertThat(all).hasText("Pick none");
        all.click();
        assertThat(go()).isDisabled();
    }

    @Test
    void thePersonaTakesThePlaceOfTheOneTheAgentCameWith() throws IOException {
        look(archive());
        page.locator("[data-part=persona] input").check();
        go().click();

        assertThat(result()).containsText("The persona is in use from the next turn.");
        assertEquals(PERSONA, souls.load().coreIdentity);
        assertEquals(MarkdownSoulStore.initial().name, souls.load().name);
        assertEquals(List.of(), stored());
    }

    @Test
    void anotherFileDropsTheList() throws IOException {
        look(archive());
        page.locator("[data-part=items] [data-pick-all]").click();

        page.setInputFiles("#other-form input[type=file]", zip("MEMORY.md", "- Likes snow"));

        assertThat(page.locator("#other-found")).isHidden();
        assertThat(result()).isEmpty();
        page.click("#other-form button");
        assertThat(row("Likes snow")).isVisible();
        assertThat(page.locator("[data-part=skills]")).isHidden();
        assertThat(go()).isDisabled();
    }

    @Test
    void whatIsNotAnArchiveOrTooLargeIsRefusedWithTheReason() throws IOException {
        look(Files.writeString(directory.resolve("notes.zip"), "not a zip"));
        assertThat(page.locator("#other-result .result-err")).isVisible();
        assertThat(page.locator("#other-found")).isHidden();

        look(Files.write(directory.resolve("large.zip"), new byte[10 * 1024 * 1024 + 1]));
        assertThat(result()).containsText("QUARKUS_HTTP_LIMITS_MAX_BODY_SIZE");

        look(zip("settings.json", "{}"));
        assertThat(result()).containsText("There is nothing new in this archive.");
        assertThat(go()).isHidden();
        assertTrue(page.locator("#other-notes").textContent().contains("settings.json"));
    }

    private Path archive() throws IOException {
        return zip("agent/MEMORY.md", "- " + HOSTILE + "\n- Likes rain\n- Key ghp_" + "a1B2".repeat(9),
                "agent/SOUL.md", PERSONA, "agent/settings.json", "{}",
                "agent/skills/" + SKILL + "/SKILL.md",
                "---\nname: " + SKILL + "\ndescription: An example\n---\n\n1. Run the script\n",
                "agent/skills/" + SKILL + "/scripts/run.sh", "echo 1");
    }

    private Path zip(String... entries) throws IOException {
        Path file = Files.createTempFile(directory, "agent", ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry(entries[i]));
                zip.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
            }
        }
        return file;
    }

    private void look(Path archive) {
        page.setInputFiles("#other-form input[type=file]", archive);
        page.click("#other-form button");
    }

    private Locator row(String text) {
        return page.locator("#other-found li", new Page.LocatorOptions().setHasText(text));
    }

    private Locator go() {
        return page.locator("#other-found button[type=submit]");
    }

    private Locator result() {
        return page.locator("#other-result");
    }

    private List<String> stored() {
        return facts.listAll().stream().filter(fact -> SOURCE.equals(fact.source())).map(FactView::text).toList();
    }
}
