package dev.omatheusmesmo.qlawkus.store.markdown;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactCorrection;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactListing;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.TranscriptScan;
import io.quarkus.arc.DefaultBean;
import io.quarkus.logging.Log;
import tools.jackson.databind.ObjectMapper;

/**
 * Markdown-backed {@link FactStore}, active when {@code qlawkus.cognition.backend=markdown}. Facts
 * are {@code .md} files (the source of truth) under {@code qlawkus.agent.facts.root}; an in-process
 * {@link InMemoryEmbeddingStore} holds their embeddings for query-relevant retrieval (top-K), with
 * a sibling JSON cache so restarts only re-embed changed facts. No database is used. The same
 * embedding store is read by {@code ActiveMemoryAugmentor}, so recall stays on the RAG seam exactly
 * like the pgvector backend - retrieved, not dumped.
 *
 * <p>
 * A fact whose content exceeds the embedding model's token limit is split into overlapping
 * segments by {@link FactChunker}; each segment is embedded under the entry id
 * {@code <factHash>#<chunkIndex>}, so one {@code .md} file maps to N in-memory vectors. This mirrors
 * the pgvector backend's chunking.
 */
@ApplicationScoped
@DefaultBean
public class MarkdownFactStore implements FactStore {

    private static final String PROBE = "Qlawkus embedding check";

    private final MarkdownFactFiles files;
    private final EmbeddingModel embeddingModel;
    private final FactChunker chunker;
    private final AgentMeters meters;
    private final InMemoryEmbeddingStore<TextSegment> store = new InMemoryEmbeddingStore<>();
    private final Map<String, IndexedFact> indexedFacts = new ConcurrentHashMap<>();
    private final Set<String> unindexedFacts = ConcurrentHashMap.newKeySet();
    private final Map<String, String> idsByHash = new ConcurrentHashMap<>();
    private final Map<String, Object> pendingWrites = new HashMap<>();
    private final Set<String> refusedFactIds = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean indexing = new AtomicBoolean();
    private volatile boolean firstRunPending;
    private volatile String lastFailure;

    @ConfigProperty(name = "qlawkus.embedding.vector-size")
    int configuredDimension;

    @Inject
    public MarkdownFactStore(AgentConfig config, EmbeddingModel embeddingModel, AgentMeters meters,
            @ConfigProperty(name = "qlawkus.embedding.model-name") Optional<String> embeddingModelName,
            ObjectMapper json) {
        this(config.facts().root(), embeddingModel,
                new FactChunker(config.facts().chunkMaxChars(), config.facts().chunkOverlapChars()), meters,
                embeddingModelName.orElse(null), json);
    }

    public MarkdownFactStore(String root, EmbeddingModel embeddingModel, String embeddingModelName,
            ObjectMapper json) {
        this(root, embeddingModel, new FactChunker(1200, 120), AgentMeters.disabled(), embeddingModelName, json);
    }

    public MarkdownFactStore(String root, EmbeddingModel embeddingModel, ObjectMapper json) {
        this(root, embeddingModel, new FactChunker(1200, 120), json);
    }

    public MarkdownFactStore(String root, EmbeddingModel embeddingModel, FactChunker chunker,
            ObjectMapper json) {
        this(root, embeddingModel, chunker, AgentMeters.disabled(), json);
    }

    public MarkdownFactStore(String root, EmbeddingModel embeddingModel, FactChunker chunker,
            AgentMeters meters, ObjectMapper json) {
        this(root, embeddingModel, chunker, meters, null, json);
    }

    private MarkdownFactStore(String root, EmbeddingModel embeddingModel, FactChunker chunker,
            AgentMeters meters, String embeddingModelName, ObjectMapper json) {
        this.files = new MarkdownFactFiles(Path.of(root), embeddingModelName, json);
        this.embeddingModel = embeddingModel;
        this.chunker = chunker;
        this.meters = meters;
    }

    /**
     * Rebuilds the in-process index from the {@code .md} files and the vectors in the JSON cache. Runs automatically as
     * the CDI {@code @PostConstruct}; also callable directly when the store is constructed outside the container (tests).
     *
     * <p>
     * It never asks the embedding model anything: whoever reads facts first waits for it, and with the provider down
     * each fact would cost a whole round of retries. A fact with no usable vector waits for {@link #indexMissing}, which
     * {@code FactIndexJob} calls right after the start.
     */
    @PostConstruct
    public void load() {
        store.removeAll();
        indexedFacts.clear();
        idsByHash.clear();
        unindexedFacts.clear();
        refusedFactIds.clear();
        lastFailure = null;
        Map<String, float[]> cache = files.loadCache();
        Map<String, float[]> kept = new LinkedHashMap<>();
        for (MarkdownFactFiles.FactRecord fact : files.loadAll()) {
            rememberOtherName(fact);
            List<Map.Entry<FactChunker.Chunk, Embedding>> cached = cachedVectors(fact, cache);
            if (cached.isEmpty()) {
                unindexedFacts.add(fact.id());
            } else {
                index(fact.id(), cached, kept);
            }
        }
        firstRunPending = !unindexedFacts.isEmpty();
        // Written again also when a fact has no vector: a line cut short by a crash hides the ones added after it.
        if (firstRunPending || kept.size() != cache.size() || files.cacheHasDecimalVectors()) {
            files.saveCache(kept);
        }
        Log.infof("Markdown fact store loaded %d segments, %d facts wait for their embeddings", kept.size(),
                unindexedFacts.size());
    }

    /** Every segment of the fact with its vector, or nothing when one of them is missing or has another length. */
    private List<Map.Entry<FactChunker.Chunk, Embedding>> cachedVectors(MarkdownFactFiles.FactRecord fact,
            Map<String, float[]> cache) {
        var chunks = chunker.chunk(fact.content(), fact.metadata());
        // Before chunk text was part of the key, #0 could be only the opening of a longer fact.
        if (chunks.size() == 1 && cache.containsKey(entryId(fact.id(), 1))) {
            return List.of();
        }
        List<Map.Entry<FactChunker.Chunk, Embedding>> cached = new ArrayList<>();
        for (FactChunker.Chunk chunk : chunks) {
            float[] vector = cache.get(cacheKey(fact.id(), chunk));
            if (vector == null || (configuredDimension > 0 && vector.length != configuredDimension)) {
                return List.of();
            }
            cached.add(Map.entry(chunk, Embedding.from(vector)));
        }
        return cached;
    }

    @Override
    public void store(String text, Map<String, Object> metadata) {
        String content = text.strip();
        String id = idOf(content);
        MarkdownFactFiles.FactRecord fact;
        Object write = new Object();
        synchronized (this) {
            if (files.exists(id)) {
                if (!unindexedFacts.contains(id) || pendingWrites.containsKey(id))
                    return;
                // A manual edit can change both the body and the metadata without renaming the file.
                fact = files.read(id);
            } else {
                fact = new MarkdownFactFiles.FactRecord(id, content, stringify(metadata));
                files.write(id, content, fact.metadata());
            }
            pendingWrites.put(id, write);
        }

        index(id, fact, write);
    }

    @Override
    public synchronized void keep(String text, Map<String, Object> metadata) {
        String content = text.strip();
        String id = idOf(content);
        if (!files.exists(id)) {
            files.write(id, content, stringify(metadata));
            unindexedFacts.add(id);
        }
    }

    @Override
    public long indexMissing() {
        if (!indexing.compareAndSet(false, true)) {
            return 0;
        }
        try {
            return indexWaiting();
        } finally {
            firstRunPending = false;
            indexing.set(false);
        }
    }

    private long indexWaiting() {
        long indexed = 0;
        for (String id : List.copyOf(unindexedFacts)) {
            MarkdownFactFiles.FactRecord fact;
            Object write = new Object();
            synchronized (this) {
                if (!unindexedFacts.contains(id) || pendingWrites.containsKey(id) || !files.exists(id)) {
                    continue;
                }
                fact = files.read(id);
                pendingWrites.put(id, write);
            }
            if (index(id, fact, write)) {
                indexed++;
            } else if (!modelAnswers()) {
                break;
            }
        }
        return indexed;
    }

    /** Tells a model that is down from one that refuses the text of one fact, which must not hold up the others. */
    private boolean modelAnswers() {
        try {
            embeddingModel.embed(PROBE);
            return true;
        } catch (RuntimeException stillDown) {
            return false;
        }
    }

    /**
     * Embeds a fact that is already on disk and makes it searchable, unless it was purged meanwhile. Never holds the
     * cache lock across a provider call nor publishes a partial fact.
     */
    private boolean index(String id, MarkdownFactFiles.FactRecord fact, Object write) {
        List<Map.Entry<FactChunker.Chunk, Embedding>> embedded;
        try {
            embedded = embed(fact.content(), fact.metadata());
        } catch (RuntimeException e) {
            synchronized (this) {
                if (pendingWrites.remove(id, write)) {
                    if (unindexedFacts.contains(id)) {
                        Log.debugf("Fact %s still has no embedding (%s)", id, Problems.describe(e));
                    } else {
                        Log.warnf("Fact %s is kept without its embedding (%s), which is tried again every few minutes", id,
                                Problems.describe(e));
                    }
                    markFailed(id, e);
                }
            }
            return false;
        }

        synchronized (this) {
            if (!pendingWrites.remove(id, write))
                return false; // purged while embedding
            Map<String, float[]> vectors = new LinkedHashMap<>();
            index(id, embedded, vectors);
            files.addToCache(vectors);
            unindexedFacts.remove(id);
            refusedFactIds.remove(id);
        }
        return true;
    }

    private List<Map.Entry<FactChunker.Chunk, Embedding>> embed(String content, Map<String, String> metadata) {
        List<Map.Entry<FactChunker.Chunk, Embedding>> embedded = new ArrayList<>();
        var chunks = chunker.chunk(content, metadata);
        meters.embedFact(chunks.size(), () -> {
            for (var chunk : chunks) {
                embedded.add(Map.entry(chunk, embeddingModel.embed(chunk.text()).content()));
            }
        });
        return embedded;
    }

    /** Files named by an earlier release, or by the owner, are found by their content instead of their name. */
    private void rememberOtherName(MarkdownFactFiles.FactRecord fact) {
        String hash = FactChunker.factHash(fact.content());
        if (!hash.equals(fact.id())) {
            idsByHash.put(hash, fact.id());
        }
    }

    private String idOf(String content) {
        String hash = FactChunker.factHash(content);
        String id = idsByHash.get(hash);
        return id != null && files.exists(id) ? id : hash;
    }

    private void index(String id, List<Map.Entry<FactChunker.Chunk, Embedding>> embedded, Map<String, float[]> cache) {
        for (var entry : embedded) {
            var chunk = entry.getKey();
            cache.put(cacheKey(id, chunk), entry.getValue().vector());
            store.add(entryId(id, chunk), entry.getValue(), segment(chunk.text(), chunk.metadata()));
        }
        indexedFacts.put(id, new IndexedFact(embedded.getFirst().getValue(), embedded.size()));
    }

    private void markFailed(String id, RuntimeException failure) {
        unindexedFacts.add(id);
        lastFailure = Problems.describe(failure);
        if (failure instanceof InvalidRequestException) {
            refusedFactIds.add(id);
        } else {
            refusedFactIds.remove(id);
        }
    }

    @Override
    public List<TextSegment> searchFacts(String query, int maxResults, double minScore) {
        return unexpired(EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed(query).content())
                .maxResults(maxResults)
                .minScore(minScore)
                .build());
    }

    @Override
    public List<TextSegment> searchFactsBySource(String query, String source, int maxResults, double minScore) {
        return unexpired(EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed(query).content())
                .maxResults(maxResults)
                .minScore(minScore)
                .filter(metadataKey("source").isEqualTo(source))
                .build());
    }

    @Override
    public List<String> listSources() {
        return files.listSources();
    }

    @Override
    public List<String> listFactTexts(int limit) {
        return listFacts(limit).stream().map(FactView::text).toList();
    }

    @Override
    public List<FactView> listFacts(int limit) {
        return newest(limit)
                .map(MarkdownFactStore::view)
                .toList();
    }

    @Override
    public FactPage list(FactQuery query) {
        return FactListing.page(files.loadAll().stream().map(MarkdownFactStore::view), query);
    }

    @Override
    public List<FactView> listAll() {
        return FactListing.withoutTranscripts(files.loadAll().stream().map(MarkdownFactStore::view));
    }

    @Override
    public void transcripts(TranscriptScan scan, Predicate<TranscriptScan.Message> reader) {
        scan.walk(files.loadAll().stream()
                .filter(fact -> MemorySource.TRANSCRIPT.value().equals(fact.metadata().get("source")))
                .map(fact -> new TranscriptScan.Message(
                        new TranscriptScan.Position(TranscriptScan.at(fact.metadata()), fact.id()),
                        fact.metadata().get("memoryId"), fact.metadata().get(FactOrigin.KEY), fact.content())),
                reader);
    }

    @Override
    public Optional<FactView> get(String id) {
        return files.loadAll().stream().map(MarkdownFactStore::view).filter(fact -> fact.id().equals(id)).findFirst();
    }

    @Override
    public synchronized boolean delete(String id) {
        List<String> names = files.namesOf(id);
        removeFacts(names);
        return !names.isEmpty();
    }

    @Override
    public FactUpdate update(String id, String text) {
        String content = text.strip();
        Optional<MarkdownFactFiles.FactRecord> stored = files.find(id);
        if (stored.isEmpty()) {
            return new FactUpdate.NotFound();
        }
        String newId = FactChunker.factId(content);
        if (newId.equals(id)) {
            return new FactUpdate.Unchanged(view(stored.get()));
        }
        if (files.find(newId).isPresent()) {
            return new FactUpdate.Duplicate(newId);
        }
        Map<String, String> metadata = FactCorrection.metadata(stored.get().metadata(), Instant.now());
        List<Map.Entry<FactChunker.Chunk, Embedding>> embedded = embed(content, metadata);

        synchronized (this) {
            List<String> earlier = files.namesOf(id);
            if (earlier.isEmpty()) {
                return new FactUpdate.NotFound();
            }
            if (files.find(newId).isPresent()) {
                return new FactUpdate.Duplicate(newId);
            }
            String name = files.writeNew(content, metadata);
            MarkdownFactFiles.FactRecord corrected = files.read(name);
            rememberOtherName(corrected);
            Map<String, float[]> vectors = new LinkedHashMap<>();
            index(name, embedded, vectors);
            files.addToCache(vectors);
            removeFacts(earlier);
            return new FactUpdate.Updated(view(corrected));
        }
    }

    private static FactView view(MarkdownFactFiles.FactRecord fact) {
        return FactListing.view(fact.content(), fact.metadata());
    }

    @Override
    public List<TextSegment> newestFacts(int limit) {
        return newest(limit).map(fact -> segment(fact.content(), fact.metadata())).toList();
    }

    @Override
    public List<TextSegment> waitingFacts(int limit) {
        if (unindexedFacts.isEmpty()) {
            return List.of();
        }
        return newest(Integer.MAX_VALUE).filter(fact -> unindexedFacts.contains(fact.id())).limit(limit)
                .map(fact -> segment(fact.content(), fact.metadata())).toList();
    }

    private Stream<MarkdownFactFiles.FactRecord> newest(int limit) {
        record DatedFact(Instant saved, MarkdownFactFiles.FactRecord fact) {
        }
        return files.loadAll().stream()
                .filter(fact -> {
                    String source = fact.metadata().get("source");
                    return MemorySource.REMEMBER_TOOL.value().equals(source)
                            || MemorySource.SEMANTIC_EXTRACTOR.value().equals(source);
                })
                .map(fact -> new DatedFact(savedAt(fact.metadata()), fact))
                .sorted(Comparator.comparing(DatedFact::saved).reversed().thenComparing(item -> item.fact().id()))
                .limit(Math.max(0, limit))
                .map(DatedFact::fact);
    }

    private static Instant savedAt(Map<String, String> metadata) {
        String saved = metadata.getOrDefault(FactListing.CREATED_AT, metadata.get(STORED_AT));
        try {
            return saved == null ? Instant.MIN : Instant.parse(saved);
        } catch (DateTimeParseException ignored) {
            return Instant.MIN;
        }
    }

    /** The first vector represents the whole fact only for single-chunk entries. */
    private record IndexedFact(Embedding first, int chunks, double norm) {
        IndexedFact(Embedding first, int chunks) {
            this(first, chunks, chunks == 1 ? Math.sqrt(dot(first.vector(), first.vector())) : 0);
        }

        double distanceTo(IndexedFact other, String text, String otherText) {
            if (chunks > 1 || other.chunks > 1) {
                return text.equals(otherText) ? 0 : Double.POSITIVE_INFINITY;
            }
            if (first.dimension() != other.first.dimension())
                return Double.POSITIVE_INFINITY;
            if (norm == 0 || other.norm == 0)
                return 1.0;
            return 1.0 - dot(first.vector(), other.first.vector()) / (norm * other.norm);
        }

        private static double dot(float[] a, float[] b) {
            double sum = 0;
            for (int i = 0; i < a.length; i++)
                sum += a[i] * b[i];
            return sum;
        }
    }

    @Override
    public long purgeNearDuplicates(double maxCosineDistance, BiPredicate<String, String> sameFact) {
        List<MarkdownFactFiles.FactRecord> facts = files.loadAll();
        List<String> toRemove = new ArrayList<>();
        for (int i = 0; i < facts.size(); i++) {
            String idA = facts.get(i).id();
            if (toRemove.contains(idA)) {
                continue;
            }
            IndexedFact a = indexedFacts.get(idA);
            if (a == null) {
                continue;
            }
            for (int j = i + 1; j < facts.size(); j++) {
                String idB = facts.get(j).id();
                if (toRemove.contains(idB)) {
                    continue;
                }
                IndexedFact b = indexedFacts.get(idB);
                if (b != null && a.distanceTo(b, facts.get(i).content(), facts.get(j).content()) < maxCosineDistance
                        && sameFact.test(facts.get(i).content(), facts.get(j).content())) {
                    toRemove.add(idB);
                }
            }
        }
        removeFacts(toRemove);
        return toRemove.size();
    }

    private static final int MAX_REVIEW_PAIRS = 250_000;

    private record Pair(DuplicateReview.Position position, String kept, String candidate) {
    }

    @Override
    public long reviewDuplicates(double maxCosineDistance, DuplicateReview review) {
        var facts = files.loadAll();
        if (facts.size() < 2)
            return 0;
        facts.sort(Comparator.comparing(MarkdownFactFiles.FactRecord::id));
        var nearest = new PriorityQueue<>(Comparator.comparing(Pair::position).reversed());
        long eligible = 0;
        int scanned = 0;
        var after = review.after();
        // Keep the boundary while paging. Deletions could otherwise pull closer pairs behind the cursor.
        var nextScan = after.until();
        scan: for (int i = 0; i < facts.size(); i++) {
            var kept = facts.get(i);
            int startRow = kept.id().compareTo(after.from().kept());
            if (startRow < 0)
                continue;
            int endRow = nextScan == null ? -1 : kept.id().compareTo(nextScan.kept());
            if (endRow > 0)
                break;
            IndexedFact a = indexedFacts.get(kept.id());
            if (a == null)
                continue;
            for (int j = i + 1; j < facts.size(); j++) {
                var candidate = facts.get(j);
                if (startRow == 0 && candidate.id().compareTo(after.from().candidate()) < 0)
                    continue;
                if (endRow == 0 && candidate.id().compareTo(nextScan.candidate()) >= 0)
                    break scan;
                if (scanned++ == MAX_REVIEW_PAIRS) {
                    nextScan = new DuplicateReview.ScanKey(kept.id(), candidate.id());
                    break scan;
                }
                IndexedFact b = indexedFacts.get(candidate.id());
                if (b == null)
                    continue;
                double distance = a.distanceTo(b, kept.content(), candidate.content());
                if (!(distance < maxCosineDistance))
                    continue;
                var position = new DuplicateReview.Position(distance, kept.id(), candidate.id(),
                        after.from(), after.until());
                if (position.compareTo(after) <= 0)
                    continue;
                eligible++;
                if (nearest.size() == review.limit()) {
                    if (position.compareTo(nearest.element().position()) >= 0)
                        continue;
                    nearest.remove();
                }
                nearest.add(new Pair(position, kept.content(), candidate.content()));
            }
        }
        Set<String> toRemove = new HashSet<>();
        for (Pair pair : nearest.stream().sorted(Comparator.comparing(Pair::position)).toList()) {
            var key = pair.position();
            if (!toRemove.contains(key.kept()) && !toRemove.contains(key.candidate())
                    && review.sameFact(pair.kept(), pair.candidate())) {
                toRemove.add(key.candidate());
            }
        }
        // Exhaust the current distance page before moving to an unexamined pair, even on a sparse scan.
        var last = nearest.isEmpty() ? after : nearest.element().position();
        review.finishPage(last, eligible - nearest.size(), nextScan);
        removeFacts(toRemove);
        return toRemove.size();
    }

    @Override
    public long purgeBySource(String source) {
        List<String> ids = new ArrayList<>();
        for (MarkdownFactFiles.FactRecord fact : files.loadAll()) {
            if (source.equals(fact.metadata().get("source"))) {
                ids.add(fact.id());
            }
        }
        removeFacts(ids);
        return ids.size();
    }

    @Override
    public long purgeExpired(Instant now) {
        List<String> ids = new ArrayList<>();
        for (MarkdownFactFiles.FactRecord fact : files.loadAll()) {
            if (FactExpiry.expired(fact.metadata(), now)) {
                ids.add(fact.id());
            }
        }
        removeFacts(ids);
        return ids.size();
    }

    @Override
    public synchronized long purgeAll() {
        pendingWrites.clear();
        List<MarkdownFactFiles.FactRecord> all = files.loadAll();
        all.forEach(fact -> files.delete(fact.id()));
        store.removeAll();
        updateCache(Map::clear);
        indexedFacts.clear();
        idsByHash.clear();
        unindexedFacts.clear();
        refusedFactIds.clear();
        lastFailure = null;
        return all.size();
    }

    @Override
    public IndexStatus indexStatus() {
        long indexed = indexedFacts.size();
        long unindexed = unindexedFacts.size();
        boolean empty = unindexed == 0;
        return new IndexStatus(indexed + unindexed, indexed, unindexed, !empty && (firstRunPending || indexing.get()),
                empty ? 0 : refusedFactIds.size(), empty ? null : lastFailure);
    }

    /** The in-process index rebuilt from the {@code .md} files; no database is involved. */
    @Override
    public EmbeddingStore<TextSegment> embeddingStore() {
        return store;
    }

    /**
     * Changes the cache file as one step. Facts are stored from several threads, so a change made on a copy read
     * earlier would drop the vectors written in between. Never call the embedding model inside it.
     */
    private synchronized void updateCache(Consumer<Map<String, float[]>> change) {
        Map<String, float[]> cache = files.loadCache();
        change.accept(cache);
        files.saveCache(cache);
    }

    /** Deletes the {@code .md} files and drops every segment (all {@code <id>#*} entries) they own. */
    private synchronized void removeFacts(Collection<String> factIds) {
        if (factIds.isEmpty()) {
            return;
        }
        factIds.forEach(files::delete);
        List<String> entryIds = new ArrayList<>();
        for (String id : factIds) {
            pendingWrites.remove(id);
            IndexedFact indexed = indexedFacts.remove(id);
            if (indexed != null) {
                for (int i = 0; i < indexed.chunks(); i++)
                    entryIds.add(entryId(id, i));
            }
        }
        if (!entryIds.isEmpty())
            store.removeAll(entryIds);
        idsByHash.values().removeAll(factIds);
        unindexedFacts.removeAll(factIds);
        refusedFactIds.removeAll(factIds);
        if (unindexedFacts.isEmpty()) {
            lastFailure = null;
        }
        updateCache(cache -> cache.keySet().removeIf(key -> belongsTo(key, factIds)));
    }

    private static boolean belongsTo(String entryId, Collection<String> factIds) {
        int hash = entryId.indexOf('#');
        return factIds.contains(hash < 0 ? entryId : entryId.substring(0, hash));
    }

    /** Keep the original keys for whole, unedited facts whose filename already hashes the embedded text. */
    private static String cacheKey(String factId, FactChunker.Chunk chunk) {
        String key = entryId(factId, chunk);
        return FactChunker.isIdOf(factId, chunk.text()) ? key : key + "#" + FactChunker.factHash(chunk.text());
    }

    private static String entryId(String factId, FactChunker.Chunk chunk) {
        return factId + "#" + chunk.metadata().get(FactChunker.CHUNK_INDEX);
    }

    private static String entryId(String factId, int chunkIndex) {
        return factId + "#" + chunkIndex;
    }

    private List<TextSegment> unexpired(EmbeddingSearchRequest request) {
        EmbeddingSearchResult<TextSegment> result = store.search(request);
        return FactExpiry.dropExpired(result.matches(), Instant.now()).stream()
                .map(EmbeddingMatch::embedded).toList();
    }

    private static TextSegment segment(String content, Map<String, String> metadata) {
        Metadata segmentMetadata = new Metadata();
        metadata.forEach(segmentMetadata::put);
        return TextSegment.from(content, segmentMetadata);
    }

    private static Map<String, String> stringify(Map<String, Object> metadata) {
        Map<String, String> out = new LinkedHashMap<>();
        metadata.forEach((key, value) -> out.put(key, value == null ? "" : value.toString()));
        return out;
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
    }
}
