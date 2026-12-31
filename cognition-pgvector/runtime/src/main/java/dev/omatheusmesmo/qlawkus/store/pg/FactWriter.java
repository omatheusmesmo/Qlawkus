package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactCorrection;
import dev.omatheusmesmo.qlawkus.store.FactListing;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import io.quarkus.logging.Log;

/**
 * Writes the segments of one fact. All of them are embedded before the first row, so a model that fails halfway leaves
 * the whole fact in rows without a vector, which {@link EmbeddingBackfill} completes, and never half a fact.
 */
final class FactWriter {

    /** What is left to do with the files once the rows have changed, or have not. */
    record FileSwap(Runnable finish, Runnable undo) {

        static final FileSwap NONE = new FileSwap(() -> {
        }, () -> {
        });
    }

    private final EmbeddingModel model;
    private final EmbeddingStore<TextSegment> vectors;
    private final EmbeddingRepository rows;
    private final AgentMeters meters;
    private final EmbeddingBackfill backfill;
    private final Map<String, Object> pending = new HashMap<>();

    FactWriter(EmbeddingModel model, EmbeddingStore<TextSegment> vectors, EmbeddingRepository rows, AgentMeters meters,
            EmbeddingBackfill backfill) {
        this.model = model;
        this.vectors = vectors;
        this.rows = rows;
        this.meters = meters;
        this.backfill = backfill;
    }

    /**
     * Keeps a fact that is not stored yet, without its vectors when the model does not answer. The model is asked with
     * no lock held, so the fact can be deleted meanwhile, and then none of it is written.
     *
     * @param saveFirst what has to be on disk before the model is asked
     */
    void write(String content, List<FactChunker.Chunk> chunks, Runnable saveFirst) {
        String id = FactChunker.factId(content);
        Object write = new Object();
        synchronized (this) {
            if (rows.existsByContent(content)) {
                Log.debugf("Fact already exists, skipping: %s", id);
                return;
            }
            saveFirst.run();
            pending.put(id, write);
        }
        List<Embedding> embedded = new ArrayList<>();
        RuntimeException failure = embed(chunks, embedded);
        synchronized (this) {
            if (!pending.remove(id, write)) {
                return;
            }
            if (failure == null) {
                save(chunks, embedded);
                return;
            }
            rows.insertWithoutVectors(chunks);
        }
        if (backfill != null) {
            backfill.somethingIsMissing();
        }
        Log.warnf("A fact is kept without its embedding (%s), which is tried again every few minutes",
                Problems.describe(failure));
    }

    /**
     * Keeps a fact without asking the model, unless it is stored or {@link #write} is working on it.
     *
     * @param saveFirst what has to be on disk before the rows
     */
    void keep(String content, List<FactChunker.Chunk> chunks, Runnable saveFirst) {
        synchronized (this) {
            if (pending.containsKey(FactChunker.factId(content)) || rows.existsByContent(content)) {
                return;
            }
            saveFirst.run();
            rows.insertWithoutVectors(chunks);
        }
        if (backfill != null) {
            backfill.somethingIsMissing();
        }
    }

    /** Deletes a fact, also one that {@link #write} is still working on. */
    synchronized boolean delete(String id, BooleanSupplier files) {
        boolean stored = files.getAsBoolean();
        stored |= pending.remove(id) != null;
        return rows.deleteFact(id) || stored;
    }

    /**
     * Puts another text in the place of a fact. The model is asked first, with no lock and no transaction, and its
     * failure reaches the caller before anything is written.
     *
     * @param chunker how the new text is cut, with what is known about it
     * @param files writes the new text to disk, for a store that keeps files too, before the rows change
     */
    FactUpdate replace(String id, String text, FactChunker chunker, BiFunction<String, Map<String, String>, FileSwap> files) {
        String content = text.strip();
        Optional<EmbeddingRepository.WholeFact> stored = rows.wholeFact(id);
        if (stored.isEmpty()) {
            return new FactUpdate.NotFound();
        }
        String newId = FactChunker.factId(content);
        if (newId.equals(id)) {
            return new FactUpdate.Unchanged(stored.get().view());
        }
        if (rows.fact(newId).isPresent()) {
            return new FactUpdate.Duplicate(newId);
        }
        Map<String, String> metadata = FactCorrection.metadata(stored.get().metadata(), Instant.now());
        List<FactChunker.Chunk> chunks = chunker.chunk(content, metadata);
        List<Embedding> embedded = new ArrayList<>();
        RuntimeException failure = embed(chunks, embedded);
        if (failure != null) {
            throw failure;
        }
        synchronized (this) {
            if (rows.fact(newId).isPresent()) {
                return new FactUpdate.Duplicate(newId);
            }
            FileSwap swap = files.apply(content, metadata);
            boolean replaced = false;
            try {
                replaced = rows.replaceFact(id, chunks, embedded);
            } finally {
                (replaced ? swap.finish() : swap.undo()).run();
            }
            return replaced ? new FactUpdate.Updated(FactListing.view(content, metadata)) : new FactUpdate.NotFound();
        }
    }

    private RuntimeException embed(List<FactChunker.Chunk> chunks, List<Embedding> embedded) {
        try {
            meters.embedFact(chunks.size(),
                    () -> chunks.forEach(chunk -> embedded.add(model.embed(chunk.text()).content())));
            return null;
        } catch (RuntimeException failure) {
            return failure;
        }
    }

    private void save(List<FactChunker.Chunk> chunks, List<Embedding> embedded) {
        for (int i = 0; i < embedded.size(); i++) {
            Metadata metadata = new Metadata();
            chunks.get(i).metadata().forEach(metadata::put);
            vectors.add(embedded.get(i), TextSegment.from(chunks.get(i).text(), metadata));
        }
    }
}
