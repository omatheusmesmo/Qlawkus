package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.ArrayList;
import java.util.List;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import io.quarkus.logging.Log;

/**
 * Writes the segments of one fact. All of them are embedded before the first row, so a model that fails halfway leaves
 * the whole fact in rows without a vector, which {@link EmbeddingBackfill} completes, and never half a fact.
 */
final class FactWriter {

    private final EmbeddingModel model;
    private final EmbeddingStore<TextSegment> vectors;
    private final EmbeddingRepository rows;
    private final AgentMeters meters;
    private final EmbeddingBackfill backfill;

    FactWriter(EmbeddingModel model, EmbeddingStore<TextSegment> vectors, EmbeddingRepository rows, AgentMeters meters,
            EmbeddingBackfill backfill) {
        this.model = model;
        this.vectors = vectors;
        this.rows = rows;
        this.meters = meters;
        this.backfill = backfill;
    }

    void write(List<FactChunker.Chunk> chunks) {
        List<Embedding> embedded = new ArrayList<>();
        try {
            meters.embedFact(chunks.size(),
                    () -> chunks.forEach(chunk -> embedded.add(model.embed(chunk.text()).content())));
        } catch (RuntimeException failure) {
            rows.insertWithoutVectors(chunks);
            if (backfill != null) {
                backfill.somethingIsMissing();
            }
            Log.warnf("A fact is kept without its embedding (%s), which is tried again every few minutes",
                    Problems.describe(failure));
            return;
        }
        for (int i = 0; i < embedded.size(); i++) {
            Metadata metadata = new Metadata();
            chunks.get(i).metadata().forEach(metadata::put);
            vectors.add(embedded.get(i), TextSegment.from(chunks.get(i).text(), metadata));
        }
    }
}
