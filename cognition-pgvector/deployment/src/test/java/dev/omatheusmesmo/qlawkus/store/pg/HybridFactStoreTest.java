package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Unit test for the hybrid fact backend: every write must land in the {@code .md} files (the source
 * of truth) AND be mirrored into the vector store. Uses a real {@link InMemoryEmbeddingStore} as the
 * mirror, a deterministic fake embedding model, and a fake {@link EmbeddingRepository} (no
 * database), so the file/mirror logic is exercised without Postgres.
 */
class HybridFactStoreTest {
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path tempDir;

    private static Map<String, Object> source(MemorySource source) {
        return Map.of("source", source.value());
    }

    private HybridFactStore store(FakeRepo repo) {
        return new HybridFactStore(tempDir.toString(), new FakeEmbeddingModel(),
                new InMemoryEmbeddingStore<>(), repo, new RecordingWriteProbe(), JSON);
    }

    private long markdownFileCount() throws IOException {
        try (Stream<Path> files = Files.list(tempDir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".md")).count();
        }
    }

    @Test
    void storeWritesFileAndMirrorsToVectorStore() throws IOException {
        HybridFactStore store = store(new FakeRepo());

        store.store("user prefers dark theme", source(MemorySource.REMEMBER_TOOL));

        assertEquals(1, markdownFileCount());
        assertEquals(List.of("user prefers dark theme"),
                store.search("user prefers dark theme", 1, 0.0));
    }

    @Test
    void storeDeduplicatesViaRepository() throws IOException {
        FakeRepo repo = new FakeRepo();
        repo.exists = true;
        HybridFactStore store = store(repo);

        store.store("already known", source(MemorySource.REMEMBER_TOOL));

        assertEquals(0, markdownFileCount());
    }

    @Test
    void aFactDeletedWhileItIsEmbeddedIsNotWritten() throws IOException {
        AtomicReference<HybridFactStore> store = new AtomicReference<>();
        List<Boolean> deleted = new ArrayList<>();
        store.set(new HybridFactStore(tempDir.toString(), new FakeEmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                deleted.add(store.get().delete(FactChunker.factId("Lives in Lisbon")));
                return super.embedAll(segments);
            }
        }, new InMemoryEmbeddingStore<>(), new FakeRepo(), new RecordingWriteProbe(), JSON));

        store.get().store("Lives in Lisbon", source(MemorySource.REMEMBER_TOOL));

        assertEquals(List.of(true), deleted);
        assertEquals(0, markdownFileCount());
        assertEquals(List.of(), store.get().search("Lives in Lisbon", 10, 0.0));
    }

    @Test
    void purgeAllDeletesFilesAndDelegatesToRepository() throws IOException {
        FakeRepo repo = new FakeRepo();
        HybridFactStore store = store(repo);
        store.store("one", source(MemorySource.REMEMBER_TOOL));
        store.store("two", source(MemorySource.REMEMBER_TOOL));

        long purged = store.purgeAll();

        assertEquals(2, purged);
        assertEquals(1, repo.deleteAllCalls);
        assertEquals(0, markdownFileCount());
    }

    @Test
    void purgeBySourceDeletesMatchingFilesAndDelegates() throws IOException {
        FakeRepo repo = new FakeRepo();
        HybridFactStore store = store(repo);
        store.store("curated", source(MemorySource.REMEMBER_TOOL));
        store.store("transcript line", source(MemorySource.TRANSCRIPT));

        store.purgeBySource(MemorySource.TRANSCRIPT.value());

        assertEquals(MemorySource.TRANSCRIPT.value(), repo.deletedSource);
        assertEquals(1, markdownFileCount());
    }

    @Test
    void purgeExpiredDeletesTheExpiredFilesAndAsksTheDatabaseTheSameInstant() throws IOException {
        FakeRepo repo = new FakeRepo();
        HybridFactStore store = store(repo);
        Instant now = Instant.parse("2026-12-14T12:00:00Z");
        store.store("stale", Map.of("source", MemorySource.REMEMBER_TOOL.value(),
                FactExpiry.KEY, FactExpiry.stamp(now.minusSeconds(60))));
        store.store("fresh", Map.of("source", MemorySource.REMEMBER_TOOL.value(),
                FactExpiry.KEY, FactExpiry.stamp(now.plusSeconds(3600))));
        store.store("durable", source(MemorySource.REMEMBER_TOOL));

        long removed = store.purgeExpired(now);

        assertEquals(now.toEpochMilli(), repo.expiredBefore);
        assertEquals(2, markdownFileCount());
        assertEquals(1, removed);
    }

    @Test
    void anExpiredFactIsNotRecalledByASearch() {
        HybridFactStore store = store(new FakeRepo());
        Instant now = Instant.now();
        store.store("stale", Map.of("source", MemorySource.REMEMBER_TOOL.value(),
                FactExpiry.KEY, FactExpiry.stamp(now.minusSeconds(60))));
        store.store("fresh", Map.of("source", MemorySource.REMEMBER_TOOL.value(),
                FactExpiry.KEY, FactExpiry.stamp(now.plusSeconds(3600))));

        assertEquals(List.of("fresh"), store.search("anything", 10, 0.0));
        assertEquals(List.of("fresh"), store.searchBySource("anything", MemorySource.REMEMBER_TOOL.value(), 10, 0.0));
    }

    /** Fake repository: in-memory flags, no EntityManager, overrides only what the store calls. */
    private static class FakeRepo extends EmbeddingRepository {

        boolean exists = false;
        int deleteAllCalls = 0;
        String deletedSource = null;
        long expiredBefore = -1;

        FakeRepo() {
            super(null);
        }

        @Override
        public boolean existsByContent(String content) {
            return exists;
        }

        @Override
        public boolean deleteFact(String id) {
            return false;
        }

        @Override
        public long deleteAll() {
            deleteAllCalls++;
            return 2;
        }

        @Override
        public long deleteExpired(long nowMillis) {
            expiredBefore = nowMillis;
            return 5;
        }

        @Override
        public long deleteBySource(String source) {
            deletedSource = source;
            return 1;
        }

        @Override
        public List<String> listSources() {
            return List.of();
        }
    }

    /** Deterministic, offline embedding model: same text always yields the same vector. */
    private static class FakeEmbeddingModel implements EmbeddingModel {

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            List<Embedding> embeddings = new ArrayList<>();
            for (TextSegment segment : segments) {
                Random random = new Random(segment.text().hashCode());
                float[] vector = new float[32];
                for (int i = 0; i < vector.length; i++) {
                    vector[i] = random.nextFloat() * 2 - 1;
                }
                embeddings.add(Embedding.from(vector));
            }
            return Response.from(embeddings);
        }

        @Override
        public int dimension() {
            return 32;
        }
    }

    @Test
    void aModelThatFailsHalfwayLeavesTheWholeFactWithoutVectors() throws IOException {
        List<FactChunker.Chunk> waiting = new ArrayList<>();
        FakeRepo repo = new FakeRepo() {
            @Override
            public void insertWithoutVectors(List<FactChunker.Chunk> chunks) {
                waiting.addAll(chunks);
            }
        };
        EmbeddingModel failsOnTheSecondSegment = new FakeEmbeddingModel() {
            private int calls;

            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                if (++calls > 1) {
                    throw new IllegalStateException("embedding provider is down");
                }
                return super.embedAll(segments);
            }
        };
        InMemoryEmbeddingStore<TextSegment> mirror = new InMemoryEmbeddingStore<>();
        String fact = "The weekly report is due on Friday. ".repeat(50).strip();

        new HybridFactStore(tempDir.toString(), failsOnTheSecondSegment, mirror, repo, new RecordingWriteProbe(), JSON)
                .store(fact, source(MemorySource.REMEMBER_TOOL));

        assertEquals(1, markdownFileCount());
        assertEquals(new FactChunker(1200, 120).chunk(fact, Map.of("source", MemorySource.REMEMBER_TOOL.value())), waiting);
        assertEquals(List.of(), mirror.search(EmbeddingSearchRequest.builder()
                .queryEmbedding(new FakeEmbeddingModel().embed(fact).content()).maxResults(5).build()).matches());
    }

    @Test
    void aFactThatIsBeingEmbeddedIsNotKeptASecondTime() throws IOException {
        List<FactChunker.Chunk> waiting = new ArrayList<>();
        FakeRepo repo = new FakeRepo() {
            @Override
            public void insertWithoutVectors(List<FactChunker.Chunk> chunks) {
                waiting.addAll(chunks);
            }
        };
        AtomicReference<HybridFactStore> store = new AtomicReference<>();
        InMemoryEmbeddingStore<TextSegment> mirror = new InMemoryEmbeddingStore<>();
        store.set(new HybridFactStore(tempDir.toString(), new FakeEmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                store.get().keep("Lives in Lisbon", source(MemorySource.REMEMBER_TOOL));
                store.get().keep("Has a boat", source(MemorySource.REMEMBER_TOOL));
                return super.embedAll(segments);
            }
        }, mirror, repo, new RecordingWriteProbe(), JSON));

        store.get().store("Lives in Lisbon", source(MemorySource.REMEMBER_TOOL));

        assertEquals(List.of("Has a boat"), waiting.stream().map(FactChunker.Chunk::text).toList());
        assertEquals(2, markdownFileCount());
        assertEquals(1, mirror.search(EmbeddingSearchRequest.builder()
                .queryEmbedding(new FakeEmbeddingModel().embed("Lives in Lisbon").content()).maxResults(5).build())
                .matches().size());
    }

    @Test
    void aFactKeptAfterItsWriteWasAskedForIsWrittenOnce() throws IOException {
        List<String> written = new ArrayList<>();
        AtomicReference<HybridFactStore> store = new AtomicReference<>();
        InMemoryEmbeddingStore<TextSegment> mirror = new InMemoryEmbeddingStore<>();
        store.set(new HybridFactStore(tempDir.toString(), new FakeEmbeddingModel(), mirror, new FakeRepo() {
            @Override
            public boolean existsByContent(String content) {
                return written.contains(content);
            }

            @Override
            public void insertWithoutVectors(List<FactChunker.Chunk> chunks) {
                chunks.forEach(chunk -> written.add(chunk.text()));
            }
        }, new RecordingWriteProbe(), JSON));
        Map<String, Object> metadata = new AbstractMap<>() {
            @Override
            public Set<Map.Entry<String, Object>> entrySet() {
                store.get().keep("Has a boat", source(MemorySource.REMEMBER_TOOL));
                return source(MemorySource.REMEMBER_TOOL).entrySet();
            }
        };

        store.get().store("Has a boat", metadata);

        assertEquals(List.of("Has a boat"), written);
        assertEquals(List.of(), store.get().search("Has a boat", 5, 0.0));
    }

    @Test
    void aFactKeptTwiceAtTheSameMomentIsWrittenOnce() throws Exception {
        List<String> written = new CopyOnWriteArrayList<>();
        CyclicBarrier bothAsked = new CyclicBarrier(2);
        HybridFactStore store = store(new FakeRepo() {
            @Override
            public boolean existsByContent(String content) {
                boolean known = written.contains(content);
                try {
                    bothAsked.await(300, TimeUnit.MILLISECONDS);
                } catch (InterruptedException | BrokenBarrierException | TimeoutException alone) {
                    return known;
                }
                return known;
            }

            @Override
            public void insertWithoutVectors(List<FactChunker.Chunk> chunks) {
                chunks.forEach(chunk -> written.add(chunk.text()));
            }
        });

        try (ExecutorService imports = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                imports.submit(() -> store.keep("Has a boat", source(MemorySource.REMEMBER_TOOL)));
            }
        }

        assertEquals(List.of("Has a boat"), written);
    }

    @Test
    void verifyWritableAsksAboutTheMirrorTable() {
        RecordingWriteProbe probe = new RecordingWriteProbe();

        new HybridFactStore(tempDir.toString(), new FakeEmbeddingModel(),
                new InMemoryEmbeddingStore<>(), new FakeRepo(), probe, JSON).verifyWritable();

        assertEquals(List.of(PgWriteProbe.Table.EMBEDDINGS), probe.probed,
                "hybrid writes both sides, so readiness must ask about the table as well as the files");
    }

    @Test
    void aRootThatCannotBeWrittenFailsTheProbe() throws IOException {
        RecordingWriteProbe probe = new RecordingWriteProbe();
        HybridFactStore store = new HybridFactStore(tempDir.toString(), new FakeEmbeddingModel(),
                new InMemoryEmbeddingStore<>(), new FakeRepo(), probe, JSON);
        Files.setPosixFilePermissions(tempDir, PosixFilePermissions.fromString("r-x------"));
        try {
            assumeFalse(Files.isWritable(tempDir), "running as root, which ignores directory permissions");
            assertThrows(UncheckedIOException.class, store::verifyWritable,
                    "the files are the source of truth, so a read-only root must fail even if pg is fine");
        } finally {
            Files.setPosixFilePermissions(tempDir, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void aTableThatCannotBeWrittenFailsTheProbe() {
        RecordingWriteProbe probe = new RecordingWriteProbe("no INSERT privilege");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                new HybridFactStore(tempDir.toString(), new FakeEmbeddingModel(),
                        new InMemoryEmbeddingStore<>(), new FakeRepo(), probe, JSON)::verifyWritable);

        assertEquals("no INSERT privilege", refused.getMessage());
    }
}
