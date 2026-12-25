package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.json.JsonMapper;

/** The memory page tells the owner where each fact came from and when it stops being valid. */
@QuarkusTest
class MemoryFactsConsoleTest {

    private static final List<String> IDS = List.of("console-owner", "console-future", "console-past", "console-legacy");

    @ConfigProperty(name = "qlawkus.agent.facts.root")
    String factsRoot;

    private MarkdownFactFiles files() {
        return new MarkdownFactFiles(Path.of(factsRoot), JsonMapper.builder().build());
    }

    @AfterEach
    void removeFacts() {
        IDS.forEach(files()::delete);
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
}
