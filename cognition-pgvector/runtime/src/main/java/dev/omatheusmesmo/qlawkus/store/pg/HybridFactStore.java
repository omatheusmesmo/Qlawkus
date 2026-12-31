package dev.omatheusmesmo.qlawkus.store.pg;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactListing;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import dev.omatheusmesmo.qlawkus.store.TranscriptScan;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import tools.jackson.databind.ObjectMapper;

/**
 * Hybrid {@link FactStore}, active when {@code qlawkus.cognition.backend=hybrid}. Facts are written
 * to {@code .md} files (the editable, git-versionable source of truth) and mirrored into pgvector;
 * retrieval runs against pgvector so it scales and persists. Chosen at boot by {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(HybridFactStore.class)
public class HybridFactStore implements FactStore {

    private final MarkdownFactFiles files;
    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;
    private final EmbeddingRepository embeddingRepository;
    private final FactChunker chunker;
    private final FactWriter writer;
    private final PgWriteProbe writeProbe;
    private final EmbeddingBackfill backfill;

    @Inject
    public HybridFactStore(AgentConfig config, EmbeddingModel embeddingModel,
            EmbeddingStore<TextSegment> embeddingStore, EmbeddingRepository embeddingRepository,
            AgentMeters meters, PgWriteProbe writeProbe, EmbeddingBackfill backfill, ObjectMapper json) {
        this(config.facts().root(), embeddingModel, embeddingStore, embeddingRepository,
                new FactChunker(config.facts().chunkMaxChars(), config.facts().chunkOverlapChars()), meters,
                writeProbe, backfill, json);
    }

    HybridFactStore(String root, EmbeddingModel embeddingModel,
            EmbeddingStore<TextSegment> embeddingStore, EmbeddingRepository embeddingRepository,
            PgWriteProbe writeProbe, ObjectMapper json) {
        this(root, embeddingModel, embeddingStore, embeddingRepository, new FactChunker(1200, 120),
                AgentMeters.disabled(), writeProbe, null, json);
    }

    private HybridFactStore(String root, EmbeddingModel embeddingModel,
            EmbeddingStore<TextSegment> embeddingStore, EmbeddingRepository embeddingRepository,
            FactChunker chunker, AgentMeters meters, PgWriteProbe writeProbe, EmbeddingBackfill backfill,
            ObjectMapper json) {
        this.files = new MarkdownFactFiles(Path.of(root), json);
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
        this.embeddingRepository = embeddingRepository;
        this.chunker = chunker;
        this.writeProbe = writeProbe;
        this.backfill = backfill;
        this.writer = new FactWriter(embeddingModel, embeddingStore, embeddingRepository, meters, backfill);
    }

    @Override
    public void store(String text, Map<String, Object> metadata) {
        String content = text.strip();
        Map<String, String> base = stringify(metadata);
        writer.write(content, chunker.chunk(content, base),
                () -> files.write(FactChunker.factHash(content), content, base));
    }

    @Override
    public void keep(String text, Map<String, Object> metadata) {
        String content = text.strip();
        Map<String, String> base = stringify(metadata);
        writer.keep(content, chunker.chunk(content, base),
                () -> files.write(FactChunker.factHash(content), content, base));
    }

    @Override
    public long indexMissing() {
        return backfill == null ? 0 : backfill.reembedIfMissing();
    }

    /** The pgvector mirror, not the {@code .md} files, so recall scales and persists like pgvector. */
    @Override
    public EmbeddingStore<TextSegment> embeddingStore() {
        return embeddingStore;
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
        return embeddingRepository.listSources();
    }

    @Override
    public List<String> listFactTexts(int limit) {
        return embeddingRepository.listFactTexts(limit);
    }

    @Override
    public List<FactView> listFacts(int limit) {
        return embeddingRepository.listFacts(limit);
    }

    @Override
    public FactPage list(FactQuery query) {
        return FactListing.page(embeddingRepository.factsFrom(query.source()).stream(), query);
    }

    @Override
    public List<FactView> listAll() {
        return FactListing.withoutTranscripts(embeddingRepository.factsFrom(null).stream());
    }

    @Override
    public void transcripts(TranscriptScan scan, Predicate<TranscriptScan.Message> reader) {
        embeddingRepository.transcripts(scan, reader);
    }

    @Override
    public Optional<FactView> get(String id) {
        return embeddingRepository.fact(id);
    }

    @Override
    public boolean delete(String id) {
        return writer.delete(id, () -> deleteFiles(id));
    }

    @Override
    public List<TextSegment> waitingFacts(int limit) {
        return backfill != null && backfill.mayBeMissing() ? embeddingRepository.waitingFacts(limit) : List.of();
    }

    /** The files go first: while one is left, the fact is still listed and a reconcile would bring it back. */
    private boolean deleteFiles(String id) {
        List<String> names = files.namesOf(id);
        names.forEach(files::delete);
        return !names.isEmpty();
    }

    /**
     * The earlier file goes last, unlike in {@link #delete}: a crash on the way leaves the earlier fact next to the new
     * one after a reconcile, and never neither.
     */
    @Override
    public FactUpdate update(String id, String text) {
        return writer.replace(id, text, chunker, (content, metadata) -> {
            List<String> earlier = files.namesOf(id);
            String name = files.writeNew(content, metadata);
            return new FactWriter.FileSwap(() -> earlier.forEach(files::delete), () -> files.delete(name));
        });
    }

    @Override
    public List<TextSegment> newestFacts(int limit) {
        return embeddingRepository.newestFacts(limit);
    }

    @Override
    public long purgeNearDuplicates(double maxCosineDistance, BiPredicate<String, String> sameFact) {
        return reviewDuplicates(maxCosineDistance, DuplicateReview.unlimited(sameFact));
    }

    @Override
    public long reviewDuplicates(double maxCosineDistance, DuplicateReview review) {
        Set<String> doomed = NearDuplicatePurge.doomed(embeddingRepository, maxCosineDistance, review);
        doomed.forEach(files::delete);
        return embeddingRepository.deleteFacts(doomed);
    }

    @Override
    public long purgeBySource(String source) {
        files.loadAll().stream()
                .filter(fact -> source.equals(fact.metadata().get("source")))
                .forEach(fact -> files.delete(fact.id()));
        return embeddingRepository.deleteBySource(source);
    }

    @Override
    public long purgeExpired(Instant now) {
        List<MarkdownFactFiles.FactRecord> expired = files.loadAll().stream()
                .filter(fact -> FactExpiry.expired(fact.metadata(), now))
                .toList();
        expired.forEach(fact -> files.delete(fact.id()));
        embeddingRepository.deleteExpired(now.toEpochMilli());
        return expired.size();
    }

    @Override
    public long purgeAll() {
        files.loadAll().forEach(fact -> files.delete(fact.id()));
        return embeddingRepository.deleteAll();
    }

    private List<TextSegment> unexpired(EmbeddingSearchRequest request) {
        EmbeddingSearchResult<TextSegment> result = embeddingStore.search(request);
        return FactExpiry.dropExpired(result.matches(), Instant.now()).stream()
                .map(EmbeddingMatch::embedded).toList();
    }

    private static Map<String, String> stringify(Map<String, Object> metadata) {
        Map<String, String> out = new LinkedHashMap<>();
        metadata.forEach((key, value) -> out.put(key, value == null ? "" : value.toString()));
        return out;
    }

    @Override
    public IndexStatus indexStatus() {
        EmbeddingRepository.EmbeddingCounts counts = embeddingRepository.counts();
        boolean indexing = backfill != null && backfill.isRunning();
        boolean clean = counts.unindexed() == 0;
        long refused = clean || backfill == null ? 0 : backfill.refusedCount();
        String failure = clean || backfill == null ? null : backfill.lastFailure();
        return new IndexStatus(counts.total(), counts.indexed(), counts.unindexed(), indexing, refused, failure);
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
        writeProbe.verify(PgWriteProbe.Table.EMBEDDINGS);
    }
}
