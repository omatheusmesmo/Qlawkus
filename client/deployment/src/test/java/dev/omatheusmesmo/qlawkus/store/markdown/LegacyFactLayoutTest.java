package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class LegacyFactLayoutTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final String LEGACY = "User keeps bees on the roof";

    @TempDir
    Path tempDir;

    @Test
    void aFactFileFromBeforeSourceAndExpiryStillLoadsAndIsNeverPurgedAsExpired() {
        new MarkdownFactFiles(tempDir, JSON).write(FactChunker.factHash(LEGACY), LEGACY,
                Map.of("source", "remember-tool", "stored_at", "2026-01-01T00:00:00Z"));

        MarkdownFactStore store = new MarkdownFactStore(tempDir.toString(), new LengthModel(), JSON);
        store.load();
        store.indexMissing();

        assertEquals(List.of(LEGACY), store.search(LEGACY, 5, 0.0));
        assertEquals(0, store.purgeExpired(Instant.parse("2099-01-01T00:00:00Z")));
        assertEquals(List.of(LEGACY), store.search(LEGACY, 5, 0.0));
        MarkdownFactFiles.FactRecord record = new MarkdownFactFiles(tempDir, JSON).loadAll().get(0);
        assertFalse(record.metadata().containsKey(FactOrigin.KEY));
        assertTrue(FactExpiry.validUntil(record.metadata()).isEmpty());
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
