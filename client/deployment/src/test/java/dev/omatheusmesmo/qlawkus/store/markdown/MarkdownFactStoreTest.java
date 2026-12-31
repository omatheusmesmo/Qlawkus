package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Unit test for the markdown fact backend: files are the source of truth, an in-process embedding
 * store gives query-relevant top-K retrieval, and a JSON cache avoids re-embedding on reload. Uses
 * a deterministic fake {@link EmbeddingModel} (same text yields the same vector) so an exact match
 * scores 1.0 - no real LLM needed.
 */
class MarkdownFactStoreTest {
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path tempDir;

    private static Map<String, Object> source(MemorySource source) {
        return Map.of("source", source.value());
    }

    /** A store as it is once the first run after a start has given every fact its vector. */
    private MarkdownFactStore freshStore(EmbeddingModel model) {
        MarkdownFactStore store = new MarkdownFactStore(tempDir.toString(), model, JSON);
        store.load();
        store.indexMissing();
        return store;
    }

    /** The first caller of any bean that reads facts waits for the load, so a slow provider must not be in it. */
    @Test
    void loadingAsksTheModelNothing() {
        factFile("the sky is blue");
        FakeEmbeddingModel model = new FakeEmbeddingModel();
        MarkdownFactStore store = new MarkdownFactStore(tempDir.toString(), model, JSON);

        store.load();

        assertEquals(0, model.embedCalls);
        assertEquals(1, store.list(FactQuery.first()).total());
        assertEquals(new FactStore.IndexStatus(1, 0, 1, true, 0, null), store.indexStatus());

        assertEquals(1, store.indexMissing());
        assertEquals(List.of("the sky is blue"), store.search("the sky is blue", 1, 0.9));
        assertEquals(new FactStore.IndexStatus(1, 1, 0, false, 0, null), store.indexStatus());
    }

    @Test
    void aModelThatIsDownAtStartCostsOneAttemptAndNotOnePerFact() {
        for (int i = 0; i < 5; i++) {
            factFile("fact " + i);
        }
        var model = new OutageModel();

        MarkdownFactStore store = freshStore(model);

        assertEquals(2, model.embedCalls, "one fact and one check");
        assertEquals(new FactStore.IndexStatus(5, 0, 5, false, 0, "IllegalStateException"), store.indexStatus());
    }

    @Test
    void theLengthOfAVectorIsNeverAskedOfTheModel() {
        factFile("the sky is blue");
        freshStore(new FakeEmbeddingModel());
        MarkdownFactStore reopened = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel() {
            @Override
            public int dimension() {
                throw new IllegalStateException("embedding provider is down");
            }
        }, JSON);

        assertDoesNotThrow(reopened::load);

        assertEquals(1, reopened.indexStatus().indexed());
    }

    @Test
    void aRunCutShortKeepsTheVectorsItPaidFor() {
        factFile("the sky is blue");
        factFile("cats enjoy fish");
        factFile("a poison fact the provider refuses");
        freshStore(new FakeEmbeddingModel(32, "poison"));

        FakeEmbeddingModel reader = new FakeEmbeddingModel();
        MarkdownFactStore reopened = new MarkdownFactStore(tempDir.toString(), reader, JSON);
        reopened.load();

        assertEquals(2, reopened.indexStatus().indexed());
        assertEquals(0, reader.embedCalls);
    }

    @Test
    void factsAreReadWhileTheyAreIndexedAndASecondRunLeavesTheFirstAlone() throws Exception {
        factFile("the sky is blue");
        var embedding = new CountDownLatch(1);
        var answer = new CountDownLatch(1);
        var store = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                embedding.countDown();
                try {
                    assertTrue(answer.await(20, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return super.embedAll(segments);
            }
        }, JSON);
        store.load();
        try (ExecutorService threads = Executors.newSingleThreadExecutor()) {
            Future<Long> run = threads.submit(store::indexMissing);
            assertTrue(embedding.await(20, TimeUnit.SECONDS));

            assertEquals(1, store.list(FactQuery.first()).total());
            assertEquals(0, store.indexMissing());
            assertTrue(store.indexStatus().indexing(), "the first run is still going on");

            answer.countDown();
            assertEquals(1, run.get(20, TimeUnit.SECONDS));
        }
        assertFalse(store.indexStatus().indexing());
    }

    /** The files are the only copy, so the new text is on disk before the earlier one goes. */
    @Test
    void aFactForgottenWhileItsCorrectionIsEmbeddedStaysForgotten() {
        String id = FactChunker.factId("Lives in Lisbon");
        var store = new AtomicReference<MarkdownFactStore>();
        store.set(freshStore(new FakeEmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                if (segments.getFirst().text().contains("Porto")) {
                    store.get().delete(id);
                }
                return super.embedAll(segments);
            }
        }));
        store.get().store("Lives in Lisbon", source(MemorySource.REMEMBER_TOOL));

        assertEquals(new FactUpdate.NotFound(), store.get().update(id, "Lives in Porto"));

        assertEquals(0, store.get().list(FactQuery.first()).total());
        assertEquals(0, store.get().indexStatus().total());
    }

    /** The owner edits files in place, so a file can carry the name of a text that is no longer in it. */
    @Test
    void aFactIsCorrectedToTheTextItsFileIsNamedAfter() {
        factFile("Lives in Lisbon");
        new MarkdownFactFiles(tempDir, JSON).write(FactChunker.factHash("Lives in Lisbon"), "Lives in Porto", Map.of());
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());

        assertInstanceOf(FactUpdate.Updated.class, store.update(FactChunker.factId("Lives in Porto"), "Lives in Lisbon"));
        store.store("Lives in Lisbon", source(MemorySource.REMEMBER_TOOL));
        assertEquals(1, store.list(FactQuery.first()).total(), "the same text is the same fact");

        FakeEmbeddingModel afterTheStart = new FakeEmbeddingModel();
        MarkdownFactStore reopened = freshStore(afterTheStart);
        assertEquals(0, afterTheStart.embedCalls, "the vector of the correction was kept");
        assertEquals(List.of("Lives in Lisbon"), reopened.search("Lives in Lisbon", 5, 0.0));
        assertInstanceOf(FactUpdate.Unchanged.class,
                reopened.update(FactChunker.factId("Lives in Lisbon"), "Lives in Lisbon"));
    }

    /**
     * A cache written by one embedding model holds vectors another cannot be compared with, even at the
     * same dimension, so a model change must re-embed rather than load them. This is the markdown half
     * of #357, where NVIDIA's retired 1024 model was replaced by a 2048 one.
     */
    @Test
    void aChangedEmbeddingModelReembedsRatherThanLoadingVectorsItCannotCompareWith() {
        MarkdownFactStore before = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(), "model-a", JSON);
        before.load();
        before.store("the owner keeps bees on the roof", source(MemorySource.REMEMBER_TOOL));

        FakeEmbeddingModel successor = new FakeEmbeddingModel(48);
        MarkdownFactStore after = new MarkdownFactStore(tempDir.toString(), successor, "model-b", JSON);
        after.load();
        after.indexMissing();

        assertEquals(1, successor.embedCalls, "the cached vector belongs to another model");
        assertFalse(after.search("bees on the roof", 5, 0.0).isEmpty(), "and the fact is still found");
    }

    /**
     * A model change embeds every fact again, which makes one provider error far more likely to land
     * there. It must cost that fact and not the others: it is tried again later, since it was never cached.
     */
    @Test
    void aFactThatFailsToEmbedAfterAModelChangeDoesNotKeepTheOthersWaiting() {
        MarkdownFactStore before = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(), "model-a", JSON);
        before.load();
        before.store("the owner keeps bees on the roof", source(MemorySource.REMEMBER_TOOL));
        before.store("a poison fact the provider refuses", source(MemorySource.REMEMBER_TOOL));

        MarkdownFactStore after = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(48, "poison"),
                "model-b", JSON);

        after.load();
        assertDoesNotThrow(after::indexMissing);

        assertFalse(after.search("bees on the roof", 5, 0.0).isEmpty(), "the other facts are found");
    }

    @Test
    void anUnchangedEmbeddingModelReusesItsCache() {
        MarkdownFactStore before = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(), "model-a", JSON);
        before.load();
        before.store("the owner keeps bees on the roof", source(MemorySource.REMEMBER_TOOL));

        FakeEmbeddingModel same = new FakeEmbeddingModel();
        new MarkdownFactStore(tempDir.toString(), same, "model-a", JSON).load();

        assertEquals(0, same.embedCalls, "a restart with the same model must not call the provider again");
    }

    /**
     * The transcript archive and the memory tools store facts from different threads, and the provider call sits
     * between reading the cache and writing it back. A vector lost there is paid for again at every boot that follows.
     */
    @Test
    void factsStoredAtTheSameTimeAllKeepTheirCachedVector() throws Exception {
        CyclicBarrier bothEmbedding = new CyclicBarrier(2);
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                try {
                    bothEmbedding.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
                    throw new IllegalStateException(e);
                }
                return super.embedAll(segments);
            }
        });
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            List<Future<?>> stored = Stream.of("the sky is blue", "cats enjoy fish")
                    .<Future<?>> map(fact -> threads.submit(() -> store.store(fact, source(MemorySource.REMEMBER_TOOL))))
                    .toList();
            for (Future<?> one : stored) {
                one.get(20, TimeUnit.SECONDS);
            }
        }

        FakeEmbeddingModel reopened = new FakeEmbeddingModel();
        assertEquals(2, freshStore(reopened).indexStatus().indexed());
        assertEquals(0, reopened.embedCalls, "both vectors were already paid for");
    }

    /** A process stopped while it wrote the cache leaves half a file, and the cache is only a derived copy. */
    @Test
    void aCacheCutShortIsRebuiltRatherThanFailingTheStore() throws IOException {
        factFile("the sky is blue");
        freshStore(new FakeEmbeddingModel());
        Path cache = tempDir.resolve(".embeddings.json");
        MarkdownFactFiles files = new MarkdownFactFiles(tempDir, JSON);
        files.saveCache(files.loadCache());
        String whole = Files.readString(cache);
        for (String cut : List.of("", whole.substring(0, whole.length() / 2))) {
            Files.writeString(cache, cut);

            MarkdownFactStore reopened = assertDoesNotThrow(() -> freshStore(new FakeEmbeddingModel()));

            assertEquals(List.of("the sky is blue"), reopened.search("the sky is blue", 1, 0.0));
            FakeEmbeddingModel reader = new FakeEmbeddingModel();
            freshStore(reader);
            assertEquals(0, reader.embedCalls, "the rebuilt cache can be read again");
        }
    }

    /** Every boot reads every vector, and a list of decimal numbers costs more than twice as much to read. */
    @Test
    void vectorsAreCachedInBinaryForm() throws IOException {
        factFile("the sky is blue");
        freshStore(new FakeEmbeddingModel()).store("cats enjoy fish", source(MemorySource.REMEMBER_TOOL));

        assertFalse(Files.readString(tempDir.resolve(".embeddings.json")).contains("["));
        assertFalse(Files.readString(tempDir.resolve(".embeddings.added.jsonl")).contains("["));
    }

    @Test
    void aCacheOfDecimalNumbersIsReadAndThenConvertedOnce() throws IOException {
        factFile("the sky is blue");
        freshStore(new FakeEmbeddingModel());
        Path cache = tempDir.resolve(".embeddings.json");
        Map<String, float[]> vectors = new MarkdownFactFiles(tempDir, JSON).loadCache();
        Files.writeString(cache, JSON.writeValueAsString(vectors));
        assertTrue(Files.readString(cache).contains("["));

        FakeEmbeddingModel reader = new FakeEmbeddingModel();
        MarkdownFactStore converted = freshStore(reader);

        assertEquals(0, reader.embedCalls);
        assertEquals(List.of("the sky is blue"), converted.search("the sky is blue", 1, 0.9));
        assertFalse(Files.readString(cache).contains("["));
        FileTime written = FileTime.fromMillis(0);
        Files.setLastModifiedTime(cache, written);
        freshStore(reader);
        assertEquals(written, Files.getLastModifiedTime(cache));
    }

    @Test
    void aReleaseWithoutTheBinaryFormStillReadsIt() throws IOException {
        float[] vector = { 0.25f, -1.5e-7f, 3f };
        MarkdownFactFiles files = new MarkdownFactFiles(tempDir, JSON);
        files.saveCache(Map.of("example#0", vector));

        Map<String, float[]> read = JSON.readValue(Files.readString(tempDir.resolve(".embeddings.json")),
                new TypeReference<Map<String, float[]>>() {
                });

        assertArrayEquals(vector, read.get("example#0"));
        assertArrayEquals(vector, files.loadCache().get("example#0"));
    }

    private long markdownFileCount() throws IOException {
        try (Stream<Path> files = Files.list(tempDir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".md")).count();
        }
    }

    @Test
    void anEditedFactUsesTheNewTextAndReusesItsNewVectorOnTheNextBoot() {
        String before = "Meet in Sydney.";
        String after = "Meet in London.";
        freshStore(new FakeEmbeddingModel()).store(before, source(MemorySource.REMEMBER_TOOL));
        new MarkdownFactFiles(tempDir, JSON).write(FactChunker.factHash(before), after,
                Map.of("source", MemorySource.REMEMBER_TOOL.value()));

        var reader = new FakeEmbeddingModel();
        var edited = freshStore(reader);
        assertEquals(1, reader.embedCalls);
        assertEquals(List.of(after), edited.search(after, 1, 0.99));
        assertTrue(edited.search(before, 1, 0.99).isEmpty());
        var reopened = new FakeEmbeddingModel();
        freshStore(reopened);
        assertEquals(0, reopened.embedCalls);
    }

    @Test
    void changingDimensionsWithTheSameModelRebuildsIncompatibleVectors() {
        var writer = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(), "model-a", JSON);
        writer.store("Meet in London.", source(MemorySource.REMEMBER_TOOL));
        var reader = new FakeEmbeddingModel(16);
        var reopened = new MarkdownFactStore(tempDir.toString(), reader, "model-a", JSON);
        reopened.configuredDimension = 16;

        reopened.load();
        reopened.indexMissing();

        assertEquals(1, reader.embedCalls);
        assertEquals(List.of("Meet in London."), reopened.search("Meet in London.", 1, 0.99));
    }

    @Test
    void aLegacyFirstChunkCannotStandInForTheWholeFact() {
        String text = "Monday in Sydney. Tuesday in London.";
        String id = FactChunker.factHash(text);
        factFile(text);
        new MarkdownFactFiles(tempDir, JSON).saveCache(Map.of(
                id + "#0", FakeEmbeddingModel.vectorFor("Monday in Sydney.", 32).vector(),
                id + "#1", FakeEmbeddingModel.vectorFor("Tuesday in London.", 32).vector()));

        var reader = new FakeEmbeddingModel();
        var store = freshStore(reader);
        assertEquals(1, reader.embedCalls);
        assertEquals(List.of(text), store.search(text, 1, 0.99));
        var reopened = new FakeEmbeddingModel();
        freshStore(reopened);
        assertEquals(0, reopened.embedCalls);
    }

    @Test
    void retryAfterAnEditIndexesOnlyTheBodyStillOnDisk() {
        String before = "Meet in Sydney.";
        String after = "Meet in London.";
        var files = new MarkdownFactFiles(tempDir, JSON);
        var model = new FakeEmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                if (embedCalls == 0) {
                    embedCalls++;
                    throw new IllegalStateException("temporary outage");
                }
                return super.embedAll(segments);
            }
        };
        var store = freshStore(model);
        store.store(before, source(MemorySource.REMEMBER_TOOL));
        assertEquals(1, store.indexStatus().unindexed());
        files.write(FactChunker.factHash(before), after, Map.of("source", MemorySource.TRANSCRIPT.value()));

        store.store(before, source(MemorySource.REMEMBER_TOOL));
        assertEquals(List.of(after), store.searchBySource(after, MemorySource.TRANSCRIPT.value(), 1, 0.99));
        assertTrue(store.search(before, 1, 0.99).isEmpty());
        assertEquals(0, store.indexStatus().unindexed());
    }

    @Test
    void changingChunkBoundariesDoesNotReuseAnEarlierVectorAtTheSamePosition() {
        String text = "The weekly report is due on Friday. ".repeat(10).strip();
        var writer = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(), new FactChunker(90, 0), JSON);
        writer.store(text, source(MemorySource.TRANSCRIPT));
        var chunker = new FactChunker(150, 0);
        var reader = new FakeEmbeddingModel();
        var reopened = new MarkdownFactStore(tempDir.toString(), reader, chunker, JSON);

        reopened.load();
        reopened.indexMissing();

        String first = chunker.chunk(text, Map.of()).getFirst().text();
        assertTrue(reader.embedCalls > 0);
        assertEquals(List.of(first), reopened.search(first, 1, 0.99));
    }

    @Test
    void storesFactAsFileAndRetrievesItByRelevance() {
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());
        store.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));
        store.store("cats enjoy fish", source(MemorySource.REMEMBER_TOOL));

        List<String> hits = store.search("the sky is blue", 1, 0.0);

        assertEquals(1, hits.size());
        assertEquals("the sky is blue", hits.get(0));
    }

    @Test
    void deduplicatesIdenticalContent() throws IOException {
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());
        store.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));
        store.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));

        assertEquals(1, markdownFileCount());
    }

    @Test
    void searchBySourceFiltersOutOtherSources() {
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());
        store.store("curated fact", source(MemorySource.REMEMBER_TOOL));
        store.store("raw transcript line", source(MemorySource.TRANSCRIPT));

        List<String> transcripts = store.searchBySource("curated fact", MemorySource.TRANSCRIPT.value(), 10, 0.0);

        assertFalse(transcripts.contains("curated fact"));
        assertTrue(transcripts.contains("raw transcript line"));
    }

    @Test
    void purgeBySourceRemovesOnlyThatSource() {
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());
        store.store("curated fact", source(MemorySource.REMEMBER_TOOL));
        store.store("raw transcript line", source(MemorySource.TRANSCRIPT));

        long purged = store.purgeBySource(MemorySource.TRANSCRIPT.value());

        assertEquals(1, purged);
        assertEquals(List.of(MemorySource.REMEMBER_TOOL.value()), store.listSources());
        assertEquals(List.of("curated fact"), store.search("curated fact", 1, 0.0));
    }

    @Test
    void purgeAllClearsFactsAndFiles() throws IOException {
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());
        store.store("one", source(MemorySource.REMEMBER_TOOL));
        store.store("two", source(MemorySource.REMEMBER_TOOL));

        long purged = store.purgeAll();

        assertEquals(2, purged);
        assertEquals(0, markdownFileCount());
        assertTrue(store.search("one", 5, 0.0).isEmpty());
    }

    @Test
    void reloadUsesEmbeddingCacheAndDoesNotReembed() {
        FakeEmbeddingModel writer = new FakeEmbeddingModel();
        MarkdownFactStore first = freshStore(writer);
        first.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));

        FakeEmbeddingModel reader = new FakeEmbeddingModel();
        MarkdownFactStore second = freshStore(reader);

        assertEquals(0, reader.embedCalls, "reload must hit the cache, not re-embed stored facts");
        assertEquals(List.of("the sky is blue"), second.search("the sky is blue", 1, 0.0));
    }

    /**
     * Two facts are stored after every turn (the transcript of both messages), so storing one must cost one
     * vector, not a parse and a rewrite of every vector the agent has.
     */
    @Test
    void storingAFactLeavesTheExistingCacheUnreadAndUnwritten() throws IOException {
        factFile("the sky is blue");
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());
        Path snapshot = tempDir.resolve(".embeddings.json");
        Files.writeString(snapshot, "whoever reads this fails, whoever writes it replaces it");

        store.store("cats enjoy fish", source(MemorySource.TRANSCRIPT));

        assertEquals("whoever reads this fails, whoever writes it replaces it", Files.readString(snapshot));
    }

    @Test
    void vectorsStoredAfterTheCacheWasWrittenAreReusedToo() {
        factFile("the sky is blue");
        freshStore(new FakeEmbeddingModel()).store("cats enjoy fish", source(MemorySource.REMEMBER_TOOL));

        FakeEmbeddingModel reader = new FakeEmbeddingModel();
        MarkdownFactStore reloaded = freshStore(reader);

        assertEquals(0, reader.embedCalls);
        assertEquals(List.of("cats enjoy fish"), reloaded.search("cats enjoy fish", 1, 0.9));
    }

    @Test
    void aVectorCutShortByACrashCostsOnlyThatFact() throws IOException {
        MarkdownFactStore store = freshStore(new FakeEmbeddingModel());
        store.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));
        store.store("cats enjoy fish", source(MemorySource.REMEMBER_TOOL));
        Path added = tempDir.resolve(".embeddings.added.jsonl");
        String lines = Files.readString(added);
        Files.writeString(added, lines.substring(0, lines.length() - 20));

        FakeEmbeddingModel reader = new FakeEmbeddingModel();
        MarkdownFactStore reloaded = freshStore(reader);

        assertEquals(1, reader.embedCalls);
        assertEquals(List.of("cats enjoy fish"), reloaded.search("cats enjoy fish", 1, 0.9));

        FakeEmbeddingModel next = new FakeEmbeddingModel();
        freshStore(next);
        assertEquals(0, next.embedCalls, "the vector computed again is not lost behind the damaged line");
    }

    @Test
    void aVectorIsNeverAddedToTheCacheOfAnotherModel() throws IOException {
        MarkdownFactStore before = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(), "model-a", JSON);
        before.load();
        before.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));
        Files.delete(tempDir.resolve(FactChunker.factHash("the sky is blue") + ".md"));

        MarkdownFactStore after = new MarkdownFactStore(tempDir.toString(), new FakeEmbeddingModel(48), "model-b", JSON);
        after.load();
        after.store("cats enjoy fish", source(MemorySource.REMEMBER_TOOL));

        MarkdownFactFiles files = new MarkdownFactFiles(tempDir, "model-b", JSON);
        assertEquals(Set.of(FactChunker.factHash("cats enjoy fish") + "#0"), files.loadCache().keySet());
    }

    private void factFile(String content) {
        new MarkdownFactFiles(tempDir, JSON).write(FactChunker.factHash(content), content,
                Map.of("source", MemorySource.REMEMBER_TOOL.value()));
    }

    @Test
    void oversizedFactBecomesOneFileButManySegmentVectors() throws IOException {
        FakeEmbeddingModel writer = new FakeEmbeddingModel();
        MarkdownFactStore store = new MarkdownFactStore(tempDir.toString(), writer, new FactChunker(100, 10), JSON);
        store.load();
        String big = "Alpha beta gamma delta epsilon zeta eta theta iota. ".repeat(15);

        store.store(big, source(MemorySource.TRANSCRIPT));

        assertEquals(1, markdownFileCount(), "an oversized fact is still a single .md file");
        assertTrue(writer.embedCalls > 1, "content over the budget is embedded as several segments");
        assertFalse(store.search("alpha beta gamma", 3, 0.0).isEmpty(), "the chunked fact is retrievable");

        FakeEmbeddingModel reader = new FakeEmbeddingModel();
        MarkdownFactStore reloaded = new MarkdownFactStore(tempDir.toString(), reader, new FactChunker(100, 10), JSON);
        reloaded.load();
        assertEquals(0, reader.embedCalls, "reload hits the per-segment cache, not the model");
    }

    /**
     * The wiring regression. Metering the fan-out inside {@link FactChunker} reported success before
     * anything had been embedded, so a store whose model rejects every call still looked healthy. The
     * meter belongs around the embed, and only a store-level test can prove it is actually attached
     * there rather than merely available.
     */
    @Test
    void aStoreWhoseEmbeddingModelFailsReportsAFailedFact() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);
        MarkdownFactStore store = new MarkdownFactStore(
                tempDir.toString(), new FailingEmbeddingModel(), new FactChunker(1200, 120), meters, JSON);

        store.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));

        assertEquals(1.0, registry.get(AgentMeters.EMBEDDING_FACTS).tag("outcome", "failure")
                .counter().count(), "the failed embed must surface as a failed fact");
    }

    /** A successful store still reports success, so the counter is not merely a failure detector. */
    @Test
    void aStoreThatEmbedsCleanlyReportsASuccessfulFact() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AgentMeters meters = new AgentMeters(registry);
        MarkdownFactStore store = new MarkdownFactStore(
                tempDir.toString(), new FakeEmbeddingModel(), new FactChunker(1200, 120), meters, JSON);
        store.load();

        store.store("the sky is blue", source(MemorySource.REMEMBER_TOOL));

        assertEquals(1.0, registry.get(AgentMeters.EMBEDDING_FACTS).tag("outcome", "success")
                .counter().count());
    }

    private static final String TRANSCRIPT = "The weekly report is due on Friday. ".repeat(12).strip();

    private MarkdownFactStore failingOnSecondChunk() {
        var model = new FakeEmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                if (embedCalls == 1) {
                    embedCalls++;
                    throw new IllegalStateException("temporary outage");
                }
                return super.embedAll(segments);
            }
        };
        var store = new MarkdownFactStore(tempDir.toString(), model, new FactChunker(100, 0), JSON);
        store.store(TRANSCRIPT, source(MemorySource.TRANSCRIPT));
        assertEquals(1, store.indexStatus().unindexed());
        return store;
    }

    @Test
    void aPartialWriteNeverLeavesSearchableSegmentsEvenAfterPurge() {
        var store = failingOnSecondChunk();
        assertEquals(1, store.purgeBySource(MemorySource.TRANSCRIPT.value()));
        assertEquals(0, store.indexStatus().total());
        assertTrue(store.search("weekly report", 10, 0.0).isEmpty());
    }

    @Test
    void aFailedFactCanBeRetriedWithoutRestartingOrDuplicatingItsFirstChunk() throws IOException {
        var store = failingOnSecondChunk();
        assertTrue(store.search("weekly report", 10, 0.0).isEmpty());
        store.store(TRANSCRIPT, source(MemorySource.TRANSCRIPT));
        assertEquals(1, markdownFileCount());
        assertEquals(1, store.indexStatus().indexed());
        assertEquals(0, store.indexStatus().unindexed());
        assertEquals(new FactChunker(100, 0).chunk(TRANSCRIPT, Map.of()).size(),
                store.searchBySource("weekly report", MemorySource.TRANSCRIPT.value(), 20, 0.0).size());
        assertEquals(1, store.purgeBySource(MemorySource.TRANSCRIPT.value()));
        assertTrue(store.search("weekly report", 10, 0.0).isEmpty());
    }

    @Test
    void factsSavedDuringAnOutageAreIndexedOnceTheModelIsBack() {
        var model = new OutageModel();
        var store = freshStore(model);
        store.store("User likes tea", source(MemorySource.REMEMBER_TOOL));
        store.store("User has a cat", source(MemorySource.REMEMBER_TOOL));
        model.embedCalls = 0;

        assertEquals(0, store.indexMissing());
        assertEquals(2, model.embedCalls, "one fact and one check, not every fact that waits");

        model.down = false;
        assertEquals(2, store.indexMissing());
        assertEquals(new FactStore.IndexStatus(2, 2, 0, false, 0, null), store.indexStatus());
        assertEquals(List.of("User has a cat"), store.search("User has a cat", 1, 0.99));
        model.embedCalls = 0;
        assertEquals(0, store.indexMissing());
        assertEquals(0, model.embedCalls);
    }

    @Test
    void aKeptFactWaitsForTheIndexAndTheModelIsNotAsked() throws IOException {
        var model = new FakeEmbeddingModel();
        var store = freshStore(model);
        store.store("User likes tea", source(MemorySource.REMEMBER_TOOL));
        model.embedCalls = 0;

        store.keep(" User has a cat\n", source(MemorySource.REMEMBER_TOOL));
        store.keep("User has a cat", source(MemorySource.TRANSCRIPT));
        store.keep("User likes tea", source(MemorySource.REMEMBER_TOOL));

        assertEquals(0, model.embedCalls);
        assertEquals(2, markdownFileCount());
        assertEquals(new FactStore.IndexStatus(2, 1, 1, false, 0, null), store.indexStatus());
        assertEquals(List.of("User has a cat"), store.waitingFacts(5).stream().map(TextSegment::text).toList());

        assertEquals(1, store.indexMissing());
        assertEquals(List.of("User has a cat"), store.search("User has a cat", 1, 0.99));
        assertEquals(List.of(), store.listFactTexts(5).stream().filter(text -> text.startsWith(" ")).toList());
    }

    @Test
    void onlyFactsWithoutTheirVectorAreWaiting() {
        var model = new OutageModel();
        var store = freshStore(model);
        model.down = false;
        store.store("User likes tea", source(MemorySource.REMEMBER_TOOL));
        assertEquals(List.of(), store.waitingFacts(5));

        model.down = true;
        store.store("User has a cat", source(MemorySource.REMEMBER_TOOL));
        store.store("I have a cat", source(MemorySource.TRANSCRIPT));
        assertEquals(List.of("User has a cat"), store.waitingFacts(5).stream().map(TextSegment::text).toList());

        model.down = false;
        store.indexMissing();
        assertEquals(List.of(), store.waitingFacts(5));
    }

    @Test
    void aTextTheModelRefusesDoesNotKeepTheOthersWaiting() {
        var model = new OutageModel();
        var store = freshStore(model);
        for (String fact : List.of("refused one", "refused two", "refused three", "User likes tea")) {
            store.store(fact, source(MemorySource.REMEMBER_TOOL));
        }
        model.down = false;

        assertEquals(1, store.indexMissing());

        assertEquals(3, store.indexStatus().unindexed());
        assertEquals(List.of("User likes tea"), store.search("User likes tea", 1, 0.99));
    }

    @Test
    void aFileEditedWhileItWaitsIsIndexedInPlace() throws IOException {
        var model = new OutageModel();
        var store = freshStore(model);
        store.store("Meet in Sydney.", source(MemorySource.REMEMBER_TOOL));
        new MarkdownFactFiles(tempDir, JSON).write(FactChunker.factHash("Meet in Sydney."), "Meet in London.",
                Map.of("source", MemorySource.REMEMBER_TOOL.value()));
        model.down = false;

        assertEquals(1, store.indexMissing());

        assertEquals(1, markdownFileCount());
        assertEquals(List.of("Meet in London."), store.search("Meet in London.", 1, 0.99));
    }

    /** Down until told otherwise, and even then it refuses some texts for good. */
    private static final class OutageModel extends FakeEmbeddingModel {

        boolean down = true;

        OutageModel() {
            super(32, "refused");
        }

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            if (down) {
                embedCalls++;
                throw new IllegalStateException("embedding provider is down");
            }
            return super.embedAll(segments);
        }
    }

    @Test
    void aPurgeDuringEmbeddingPreventsTheFinishedWriteFromReappearing() {
        class PurgingModel extends FakeEmbeddingModel {
            MarkdownFactStore store;

            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                if (embedCalls == 0) {
                    assertEquals(1, store.purgeBySource(MemorySource.TRANSCRIPT.value()));
                }
                return super.embedAll(segments);
            }
        }
        var model = new PurgingModel();
        model.store = freshStore(model);
        model.store.store(TRANSCRIPT, source(MemorySource.TRANSCRIPT));
        assertEquals(0, model.store.indexStatus().total());
        assertTrue(model.store.search("weekly report", 10, 0.0).isEmpty());
    }

    @Test
    void aMissingCacheCannotLeaveDeletedChunksInMemory() throws IOException {
        var store = freshStore(new FakeEmbeddingModel());
        store.store(TRANSCRIPT, source(MemorySource.TRANSCRIPT));
        Files.delete(tempDir.resolve(".embeddings.added.jsonl"));

        assertEquals(1, store.purgeBySource(MemorySource.TRANSCRIPT.value()));
        assertTrue(store.search("weekly report", 10, 0.0).isEmpty());
    }

    /** An embedding model that always rejects, standing in for a provider outage. */
    private static final class FailingEmbeddingModel implements EmbeddingModel {

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            throw new IllegalStateException("embedding provider is down");
        }

        @Override
        public int dimension() {
            return 32;
        }
    }

    /** Deterministic, offline embedding model: same text always yields the same vector. */
    private static class FakeEmbeddingModel implements EmbeddingModel {

        int embedCalls = 0;
        private final int dimension;
        private final String refused;

        FakeEmbeddingModel() {
            this(32);
        }

        FakeEmbeddingModel(int dimension) {
            this(dimension, null);
        }

        FakeEmbeddingModel(int dimension, String refused) {
            this.dimension = dimension;
            this.refused = refused;
        }

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            embedCalls += segments.size();
            List<Embedding> embeddings = new ArrayList<>();
            for (TextSegment segment : segments) {
                if (refused != null && segment.text().contains(refused)) {
                    throw new IllegalStateException("the provider refused this input");
                }
                embeddings.add(vectorFor(segment.text(), dimension));
            }
            return Response.from(embeddings);
        }

        @Override
        public int dimension() {
            return dimension;
        }

        private static Embedding vectorFor(String text, int dimension) {
            Random random = new Random(text.hashCode());
            float[] vector = new float[dimension];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = random.nextFloat() * 2 - 1;
            }
            return Embedding.from(vector);
        }
    }
}
