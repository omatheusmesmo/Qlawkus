package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.cognition.review.FactContradictions;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.json.JsonMapper;

/** The memory page tells the owner where each fact came from and when it stops being valid. */
@QuarkusTest
class MemoryFactsConsoleTest {

    @ConfigProperty(name = "qlawkus.agent.facts.root")
    String factsRoot;

    @Inject
    FactContradictions contradictions;

    private MarkdownFactFiles files() {
        return new MarkdownFactFiles(Path.of(factsRoot), JsonMapper.builder().build());
    }

    @AfterEach
    void removeFacts() {
        MarkdownFactFiles files = files();
        files.loadAll().stream().map(MarkdownFactFiles.FactRecord::id).filter(id -> id.startsWith("console-"))
                .forEach(files::delete);
    }

    @Test
    void eachFactShowsItsSourceItsOriginAndItsExpiry() {
        MarkdownFactFiles files = files();
        files.write("console-owner", "Console owner fact", Map.of("source", "remember-tool", "origin", "owner"));
        files.write("console-future", "Console future fact", Map.of("source", "remember-tool", "origin", "observed",
                FactExpiry.KEY, FactExpiry.stamp(Instant.parse("2099-01-01T00:00:00Z"))));
        files.write("console-past", "Console past fact", Map.of("source", "remember-tool", "origin", "observed",
                FactExpiry.KEY, FactExpiry.stamp(Instant.parse("2020-01-01T00:00:00Z"))));
        files.write("console-legacy", "Console legacy fact", Map.of("source", "semantic-extractor"));

        ConsoleAuth.session()
                .when().get("/console/memory")
                .then().statusCode(200)
                .body(containsString("Console owner fact"))
                .body(containsString("no expiry"))
                .body(containsString("expires 2099-01-01 00:00 UTC"))
                .body(containsString("expired 2020-01-01 00:00 UTC"))
                .body(containsString("Console legacy fact"))
                .body(containsString("unknown"));
    }

    @Test
    void eachFactCardCarriesItsStateSoAnExpiredFactStandsOut() {
        MarkdownFactFiles files = files();
        files.write("console-owner", "Console owner fact", Map.of("source", "remember-tool", "origin", "owner"));
        files.write("console-past", "Console past fact", Map.of("source", "remember-tool", "origin", "observed",
                FactExpiry.KEY, FactExpiry.stamp(Instant.parse("2020-01-01T00:00:00Z"))));

        ConsoleAuth.session()
                .when().get("/console/memory")
                .then().statusCode(200)
                .body(containsString("data-state=\"permanent\""))
                .body(containsString("data-state=\"expired\""));
    }

    @Test
    void theOwnerFindsAFactByAWordInItWhateverTheCaseOrTheAccents() {
        write("console-coffee", "The owner likes CAFÉ in the morning", "remember-tool", 1);
        write("console-tea", "The owner keeps tea at work", "semantic-extractor", 2);

        String found = facts("?text=cafe");
        assertThat(found, containsString("The owner likes CAFÉ in the morning"));
        assertThat(found, not(containsString("The owner keeps tea at work")));

        String fromExtractor = facts("?source=semantic-extractor&text=owner");
        assertThat(fromExtractor, containsString("The owner keeps tea at work"));
        assertThat(fromExtractor, not(containsString("The owner likes CAFÉ in the morning")));
    }

    @Test
    void theFilterStaysInTheLinksToTheOtherPages() {
        for (int i = 10; i < 31; i++) {
            write("console-paged-" + i, "Paged & counted fact " + i, "remember-tool", i);
        }

        String first = facts("?text=paged%20%26");
        assertThat(first, containsString("1 to 20 of 21"));
        assertThat(first, containsString("Paged &amp; counted fact 30"));
        assertThat(first, not(containsString("counted fact 10")));
        assertThat(first, containsString("text=paged+%26&amp;source=&amp;page=1"));

        String second = facts("?text=paged+%26&source=&page=1");
        assertThat(second, containsString("21 to 21 of 21"));
        assertThat(second, containsString("counted fact 10"));
        assertThat("a page that no longer exists shows the last one", facts("?text=paged%20%26&page=7"),
                containsString("21 to 21 of 21"));
    }

    @Test
    void onlyAFilterGetsTheFactsAlone() {
        assertThat(facts(""), not(containsString("<html")));
        ConsoleAuth.session().header("HX-Request", "true").header("HX-History-Restore-Request", "true")
                .when().get("/console/memory")
                .then().statusCode(200)
                .body(containsString("<html"));
    }

    @Test
    void whatAFactSaysIsTextAndNeverMarkupOrATemplate() {
        write("console-markup", "<script>alert('fact')</script> {{expression}} {f.id} \" onclick=\"alert(1)", "remember-tool",
                1);

        String html = facts("?text=alert");
        assertThat(html, containsString(
                "&lt;script&gt;alert(&#39;fact&#39;)&lt;/script&gt; {{expression}} {f.id} &quot; onclick=&quot;alert(1)"));
        assertThat(html, not(containsString("<script>alert")));
        assertThat(html, not(containsString("\" onclick=\"alert(1)")));
    }

    @Test
    void theForgetButtonNamesTheFactAndSaysWhatElseGoes() {
        write("console-plain", "Forgettable plain fact", "remember-tool", 1);
        write("console-journal", "Forgettable journal of a day", "episodic-consolidator", 2);

        String plain = facts("?text=forgettable&source=remember-tool");
        assertThat(plain,
                containsString("hx-delete=\"/api/admin/memory/facts/" + FactChunker.factId("Forgettable plain fact")));
        assertThat(plain, containsString("data-confirm-target=\"Forgettable plain fact\""));
        assertThat(plain, not(containsString("journal of that day")));
        assertThat(facts("?text=forgettable&source=episodic-consolidator"), containsString("journal of that day"));
    }

    @Test
    void aLinkFromTheChatShowsOneFact() {
        write("console-linked", "Linked fact", "remember-tool", 1);
        write("console-near", "Linked fact and another one", "remember-tool", 2);

        String one = facts("?fact=" + FactChunker.factId("Linked fact"));
        assertThat(one, containsString("Showing one fact"));
        assertThat(one, containsString("1 to 1 of 1"));
        assertThat(one, not(containsString("and another one")));

        assertThat(facts("?fact=" + FactChunker.factId("Never stored")), containsString("no longer stored"));
        String all = facts("?fact=not-an-id&text=linked");
        assertThat(all, containsString("and another one"));
        assertThat(all, not(containsString("Showing one fact")));
    }

    @Test
    void aFactIsCorrectedInItsCardAndARecordOfWhatHappenedIsNot() {
        write("console-wrong", "Correctable <b>fact</b>", "semantic-extractor", 1);
        write("console-day", "Correctable journal of a day", "episodic-consolidator", 2);
        write("console-message", "Correctable message", "transcript", 3);

        String fact = facts("?text=correctable&source=semantic-extractor");
        assertThat(fact,
                containsString("hx-put=\"/api/admin/memory/facts/" + FactChunker.factId("Correctable <b>fact</b>")));
        assertThat(fact, containsString(
                "maxlength=\"" + FactStore.MAX_FACT_CHARS + "\" required>Correctable &lt;b&gt;fact&lt;/b&gt;</textarea>"));
        assertThat(facts("?text=correctable&source=episodic-consolidator"), not(containsString("hx-put")));
        assertThat(facts("?text=correctable&source=transcript"), not(containsString("hx-put")));
    }

    @Test
    void theOwnerDecidesOnTwoFactsThatContradictEachOther() {
        write("console-dark", "Prefers the <b>dark</b> theme", "remember-tool", 1);
        String lighter = "Prefers the light theme " + UUID.randomUUID();
        write("console-light", lighter, "remember-tool", 2);
        String dark = FactChunker.factId("Prefers the <b>dark</b> theme");
        String light = FactChunker.factId(lighter);
        assertThat(page(), not(containsString("Facts that contradict each other")));

        contradictions.add(dark, light);

        String html = page();
        assertThat(html, containsString("Facts that contradict each other"));
        assertThat(html, containsString("hx-post=\"/api/admin/memory/contradictions/" + dark + "/" + light + "/keep\""
                + " data-confirm-action=\"Forget the other fact\" data-confirm-target=\"" + lighter + "\""));
        assertThat(html, containsString("hx-post=\"/api/admin/memory/contradictions/" + light + "/" + dark + "/keep\""));
        assertThat(html, not(containsString("<b>dark</b>")));

        ConsoleAuth.session().post("/api/admin/memory/contradictions/" + light + "/" + dark + "/keep-both").then()
                .statusCode(204);
        assertThat(page(), not(containsString("Facts that contradict each other")));
    }

    private static String page() {
        return ConsoleAuth.session().when().get("/console/memory").then().statusCode(200).extract().asString();
    }

    private void write(String name, String text, String source, int day) {
        files().write(name, text, Map.of("source", source, "origin", "owner", FactStore.STORED_AT,
                Instant.parse("2026-11-01T10:00:00Z").plus(Duration.ofDays(day)).toString()));
    }

    private static String facts(String query) {
        return ConsoleAuth.session().header("HX-Request", "true").urlEncodingEnabled(false)
                .when().get("/console/memory" + query)
                .then().statusCode(200)
                .extract().asString();
    }
}
