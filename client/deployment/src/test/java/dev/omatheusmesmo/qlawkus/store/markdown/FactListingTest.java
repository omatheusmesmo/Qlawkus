package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class FactListingTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Instant UNTIL = Instant.parse("2026-12-20T12:00:00Z");

    @TempDir
    Path tempDir;

    private MarkdownFactStore store() {
        MarkdownFactStore store = new MarkdownFactStore(tempDir.toString(), new LengthModel(), JSON);
        store.load();
        return store;
    }

    private FactView named(List<FactView> facts, String text) {
        return facts.stream().filter(fact -> fact.text().equals(text)).findFirst().orElseThrow();
    }

    @Test
    void eachFactShowsItsSourceItsOriginAndWhenItStopsBeingValid() {
        MarkdownFactStore store = store();
        store.store("User prefers dark mode", Map.of("source", MemorySource.REMEMBER_TOOL.value(),
                FactOrigin.KEY, FactOrigin.OWNER.value()));
        store.store("The staging server listens on port 5433", Map.of("source", MemorySource.REMEMBER_TOOL.value(),
                FactOrigin.KEY, FactOrigin.OBSERVED.value(), FactExpiry.KEY, FactExpiry.stamp(UNTIL)));

        List<FactView> facts = store.listFacts(10);

        FactView owner = named(facts, "User prefers dark mode");
        assertEquals(MemorySource.REMEMBER_TOOL.value(), owner.source());
        assertEquals(FactOrigin.OWNER.value(), owner.origin());
        assertNull(owner.validUntil());
        FactView observed = named(facts, "The staging server listens on port 5433");
        assertEquals(FactOrigin.OBSERVED.value(), observed.origin());
        assertEquals(UNTIL, observed.validUntil());
    }

    @Test
    void aFactFromBeforeOriginAndExpiryListsWithNeitherAndAnUnreadableExpiryReadsAsNone() {
        new MarkdownFactFiles(tempDir, JSON).write("legacy", "User keeps bees on the roof",
                Map.of("source", "remember-tool", "stored_at", "2026-01-01T00:00:00Z"));
        new MarkdownFactFiles(tempDir, JSON).write("garbled", "User owns a kayak",
                Map.of("source", "semantic-extractor", FactExpiry.KEY, "next tuesday"));

        List<FactView> facts = store().listFacts(10);

        assertNull(named(facts, "User keeps bees on the roof").origin());
        assertNull(named(facts, "User keeps bees on the roof").validUntil());
        assertNull(named(facts, "User owns a kayak").validUntil());
    }

    @Test
    void transcriptsAndJournalsAreNotListedAndTheLimitHolds() {
        MarkdownFactStore store = store();
        store.store("Fact one", Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        store.store("Fact two", Map.of("source", MemorySource.SEMANTIC_EXTRACTOR.value()));
        store.store("Fact three", Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        store.store("a chat line", Map.of("source", MemorySource.TRANSCRIPT.value()));

        assertEquals(2, store.listFacts(2).size());
        assertEquals(3, store.listFacts(10).size());
    }

    @Test
    void bothListsLimitTheNewestCuratedFactsRegardlessOfDirectoryOrder() {
        var files = new MarkdownFactFiles(tempDir, JSON);
        for (String id : List.of("a", "b", "c", "d")) {
            files.write(id, "placeholder", Map.of());
        }
        var ids = files.loadAll().stream().map(MarkdownFactFiles.FactRecord::id).toList();
        files.write(ids.get(0), "Undated", Map.of("source", "remember-tool", "createdAt", "unknown"));
        files.write(ids.get(1), "Original", Map.of("source", "remember-tool", "createdAt", "2026-06-01T12:00:00Z"));
        files.write(ids.get(2), "Update", Map.of("source", "semantic-extractor", "createdAt", "2026-06-01T12:00:00.1Z"));
        files.write(ids.get(3), "Newer chat", Map.of("source", "transcript", "createdAt", "2026-06-01T13:00:00Z"));

        var store = store();
        assertEquals(List.of("Update", "Original"), store.listFacts(2).stream().map(FactView::text).toList());
        assertEquals(List.of("Update", "Original"), store.listFactTexts(2));
        assertEquals(List.of("Update", "Original", "Undated"), store.listFactTexts(3));
        assertEquals(List.of(), store.listFacts(0));
        assertEquals(List.of(), store.listFactTexts(0));
    }

    private static final class LengthModel implements EmbeddingModel {

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            List<Embedding> vectors = new ArrayList<>();
            for (TextSegment segment : segments) {
                vectors.add(Embedding.from(new float[] { segment.text().length(), 1f }));
            }
            return Response.from(vectors);
        }

        @Override
        public int dimension() {
            return 2;
        }
    }
}
