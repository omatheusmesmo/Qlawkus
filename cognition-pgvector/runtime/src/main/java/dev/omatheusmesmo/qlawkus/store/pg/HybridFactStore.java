package dev.omatheusmesmo.qlawkus.store.pg;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import io.quarkus.logging.Log;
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
    private final AgentMeters meters;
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
        this.meters = meters;
        this.writeProbe = writeProbe;
        this.backfill = backfill;
    }

    @Override
    public void store(String content, Map<String, Object> metadata) {
        if (embeddingRepository.existsByContent(content)) {
            Log.debugf("Fact already exists, skipping: %s", FactChunker.factHash(content));
            return;
        }
        Map<String, String> base = stringify(metadata);
        files.write(FactChunker.factHash(content), content, base);
        List<FactChunker.Chunk> chunks = chunker.chunk(content, base);
        meters.embedFact(chunks.size(), () -> {
            for (FactChunker.Chunk chunk : chunks) {
                Metadata segmentMetadata = new Metadata();
                chunk.metadata().forEach(segmentMetadata::put);
                Embedding embedding = embeddingModel.embed(chunk.text()).content();
                embeddingStore.add(embedding, TextSegment.from(chunk.text(), segmentMetadata));
            }
        });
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
    public List<String> searchBySource(String query, String source, int maxResults, double minScore) {
        return unexpired(EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed(query).content())
                .maxResults(maxResults)
                .minScore(minScore)
                .filter(metadataKey("source").isEqualTo(source))
                .build()).stream().map(TextSegment::text).toList();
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
