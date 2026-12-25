package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ExpiredFactPurgeTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    @TempDir
    Path tempDir;

    private MarkdownFactStore store() {
        MarkdownFactStore store = new MarkdownFactStore(tempDir.toString(), new LengthModel(), JSON);
        store.load();
        return store;
    }

    private static Map<String, Object> validUntil(Instant instant) {
        return Map.of("source", "remember-tool", FactExpiry.KEY, FactExpiry.stamp(instant));
    }

    @Test
    void onlyTheFactsWhoseInstantHasPassedAreRemoved() {
        MarkdownFactStore store = store();
        store.store("The staging server listens on port 5433", validUntil(NOW.minusSeconds(60)));
        store.store("The build agent has Java 25", validUntil(NOW.plusSeconds(3600)));
        store.store("User keeps bees on the roof", Map.of("source", "remember-tool"));

        long removed = store.purgeExpired(NOW);

        assertEquals(1, removed);
        List<String> left = store.listFactTexts(10);
        assertEquals(2, left.size());
        assertTrue(left.contains("The build agent has Java 25"));
        assertTrue(left.contains("User keeps bees on the roof"));
    }

    @Test
    void aPurgedFactIsGoneFromTheFilesAndFromRecallAfterAReload() {
        MarkdownFactStore store = store();
        store.store("The staging server listens on port 5433", validUntil(NOW.minusSeconds(60)));

        store.purgeExpired(NOW);

        assertTrue(store().search("The staging server listens on port 5433", 5, 0.0).isEmpty());
        assertTrue(new MarkdownFactFiles(tempDir, JSON).loadAll().isEmpty());
    }

    @Test
    void anExpiredFactIsNotRecalledByASearchBeforeTheReviewRemovesIt() {
        MarkdownFactStore store = store();
        Instant now = Instant.now();
        store.store("The staging server listens on port 5433", validUntil(now.minusSeconds(60)));
        store.store("The build agent has Java 25", validUntil(now.plusSeconds(3600)));

        assertEquals(List.of("The build agent has Java 25"), store.search("anything", 10, 0.0));
        assertEquals(List.of("The build agent has Java 25"), store.searchBySource("anything", "remember-tool", 10, 0.0));
    }

    @Test
    void aSecondPurgeFindsNothingLeftToRemove() {
        MarkdownFactStore store = store();
        store.store("The staging server listens on port 5433", validUntil(NOW.minusSeconds(60)));

        assertEquals(1, store.purgeExpired(NOW));
        assertEquals(0, store.purgeExpired(NOW));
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
