package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;

import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.json.JsonMapper;

/** The owner finds and takes away past conversations without leaving the console. */
@QuarkusTest
class ConversationsConsoleTest {

    private static final String PAGE = "/console/conversations";

    @ConfigProperty(name = "qlawkus.agent.facts.root")
    String factsRoot;

    @Inject
    OwnerSessions sessions;

    @AfterEach
    void removeMessages() {
        MarkdownFactFiles files = files();
        files.loadAll().stream().map(MarkdownFactFiles.FactRecord::id).filter(id -> id.startsWith("said-"))
                .forEach(files::delete);
    }

    @Test
    void onlyTheOwnerSeesThem() {
        ConsoleAuth.assertRequiresLogin(PAGE);
    }

    @Test
    void anOldAnswerIsFoundByAWordInItAndShowsWhoSaidItWhenAndWhere() {
        String conversation = sessions.createTask("Paint the house", Lifetime.PERSISTENT).id();
        said("answer", "AI: The living room is Example Blue.", "2026-03-01T13:05:00.000002Z", conversation, "external");
        said("question", "USER: Which paint did we use?", "2026-03-01T13:05:00.000001Z", conversation, "owner");

        String found = page("?q=blue");

        assertThat(found, containsString("1 message, newest first."));
        assertThat(found, containsString("The living room is Example Blue."));
        assertThat(found, containsString("<strong>Agent</strong>"));
        assertThat(found, containsString("2026-03-01 10:05:00"));
        assertThat(found, containsString(">Paint the house</a>"));
        assertThat(found, containsString("from outside content"));
        assertThat(found, not(containsString("Which paint did we use?")));

        String all = page("?q=paint&session=" + conversation);
        assertThat(all, containsString("Only in <strong>Paint the house</strong>"));
        assertThat(all, containsString("name=\"session\" value=\"" + conversation + "\""));
        assertThat(all, containsString("href=\"/console/conversations?q=paint\""));
    }

    @Test
    void whatWasSaidIsShownAsText() {
        said("markup", "USER: <script>alert('hi')</script> **bold**", "2026-03-01T10:00:00Z", "gone", null);

        String found = page("?q=bold");

        assertThat(found, not(containsString("<script>alert")));
        assertThat(found, containsString("&lt;script&gt;alert(&#39;hi&#39;)&lt;/script&gt; **bold**"));
        assertThat("a session that is gone goes by its id", found, containsString(">gone</a>"));
    }

    @Test
    void aSearchKeepsItsPlaceInTheLinks() {
        for (int i = 10; i < 31; i++) {
            said("paged-" + i, "USER: Paged & counted " + i, "2026-03-01T10:00:" + i + "Z", "gone", null);
        }

        String first = page("?q=%22paged%20%26%20counted%22&role=user");
        assertThat(first, containsString("20 messages, newest first, and there are older ones."));
        assertThat(first, containsString("Paged &amp; counted 30"));
        assertThat(first, not(containsString("counted 10<")));
        String older = first.substring(first.indexOf("rel=\"next\" href=\"") + 17);
        older = older.substring(0, older.indexOf('"')).replace("&amp;", "&");
        assertTrue(older.startsWith(PAGE + "?") && older.contains("role=user"), older);

        String second = ConsoleAuth.session().urlEncodingEnabled(false).get(older).then().statusCode(200).extract().asString();
        assertThat(second, containsString("Paged &amp; counted 10"));
        assertThat(second, not(containsString("counted 11<")));
        assertThat(second, containsString("rel=\"first\""));
        assertThat(second, not(containsString("rel=\"next\"")));
    }

    @Test
    void theExportIsOfferedForAClosedRangeAndHoldsTheSameSearch() {
        said("exported", "USER: Take me away", "2026-03-01T10:00:00Z", "gone", null);

        assertThat(page("?from=2026-03-01"), containsString("Choose both days to export the conversations."));
        String found = page("?q=away&from=2026-03-01&to=2026-03-02");
        String link = "/api/admin/memory/transcripts/export?q=away&from=2026-03-01&to=2026-03-02";
        assertThat(found, containsString("href=\"" + link.replace("&", "&amp;") + "\" download"));
        ConsoleAuth.session().urlEncodingEnabled(false).get(link).then().statusCode(200).body(containsString("Take me away"));
    }

    @Test
    void aSearchThatCannotBeReadSaysWhyAndKeepsWhatWasTyped() {
        String found = page("?q=!!");

        assertThat(found, containsString("The search text needs a letter or a digit"));
        assertThat(found, containsString("value=\"!!\""));
        assertThat(page("?from=2026-03-02&to=2026-03-01"), containsString("to must not be before from"));
    }

    @Test
    void theBrowserKeepsNoCopyOfThePageForItsBackButton() {
        assertThat(page(""), containsString("hx-history=\"false\""));
        assertThat(ConsoleAuth.session().get("/console/memory").asString(), containsString("hx-history=\"false\""));
    }

    @Test
    void aFilterGetsTheMessagesAlone() {
        String alone = ConsoleAuth.session().header("HX-Request", "true").get(PAGE + "?q=nothing-like-this").then()
                .statusCode(200).extract().asString();
        assertThat(alone, not(containsString("<html")));
        assertThat(alone, containsString("No message found."));

        ConsoleAuth.session().header("HX-Request", "true").header("HX-History-Restore-Request", "true").get(PAGE).then()
                .statusCode(200).body(containsString("<html"));
    }

    private String page(String query) {
        return ConsoleAuth.session().urlEncodingEnabled(false).when().get(PAGE + query).then().statusCode(200).extract()
                .asString();
    }

    private void said(String name, String text, String at, String session, String origin) {
        files().write("said-" + name, text, Map.of("source", "transcript", "memoryId", session, FactStore.STORED_AT, at,
                "origin", origin == null ? "" : origin));
    }

    private MarkdownFactFiles files() {
        return new MarkdownFactFiles(Path.of(factsRoot), JsonMapper.builder().build());
    }
}
