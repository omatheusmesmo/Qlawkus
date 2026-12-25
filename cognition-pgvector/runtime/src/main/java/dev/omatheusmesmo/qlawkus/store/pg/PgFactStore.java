package dev.omatheusmesmo.qlawkus.store.pg;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

import jakarta.annotation.PostConstruct;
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
import io.quarkus.logging.Log;

/**
 * Postgres/pgvector-backed {@link FactStore}, active when {@code qlawkus.cognition.backend=pgvector}. Chosen at boot by
 * {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(PgFactStore.class)
public class PgFactStore implements FactStore {

    private final PgWriteProbe writeProbe;
    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;
    private final EmbeddingRepository embeddingRepository;
    private final AgentConfig agentConfig;
    private final AgentMeters meters;
    private final EmbeddingBackfill backfill;

    private FactChunker chunker;

    @Inject
    public PgFactStore(PgWriteProbe writeProbe, EmbeddingModel embeddingModel, EmbeddingStore<TextSegment> embeddingStore,
            EmbeddingRepository embeddingRepository, AgentConfig agentConfig, AgentMeters meters, EmbeddingBackfill backfill) {
        this.writeProbe = writeProbe;
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
        this.embeddingRepository = embeddingRepository;
        this.agentConfig = agentConfig;
        this.meters = meters;
        this.backfill = backfill;
    }

    @PostConstruct
    void init() {
        chunker = new FactChunker(agentConfig.facts().chunkMaxChars(),
                agentConfig.facts().chunkOverlapChars());
    }

    @Override
    public void store(String content, Map<String, Object> metadata) {
        if (embeddingRepository.existsByContent(content)) {
            Log.debugf("Fact already exists, skipping: %s", FactChunker.factHash(content));
            return;
        }
        List<FactChunker.Chunk> chunks = chunker.chunk(content, stringify(metadata));
        meters.embedFact(chunks.size(), () -> {
            for (FactChunker.Chunk chunk : chunks) {
                Metadata segmentMetadata = new Metadata();
                chunk.metadata().forEach(segmentMetadata::put);
                Embedding embedding = embeddingModel.embed(chunk.text()).content();
                embeddingStore.add(embedding, TextSegment.from(chunk.text(), segmentMetadata));
            }
        });
    }

    private static Map<String, String> stringify(Map<String, Object> metadata) {
        Map<String, String> out = new LinkedHashMap<>();
        metadata.forEach((key, value) -> out.put(key, value == null ? "" : value.toString()));
        return out;
    }

    @Override
    public EmbeddingStore<TextSegment> embeddingStore() {
        return embeddingStore;
    }

    @Override
    public List<String> search(String query, int maxResults, double minScore) {
        Embedding queryEmbedding = embeddingModel.embed(query).content();
        EmbeddingSearchResult<TextSegment> results = embeddingStore.search(
                EmbeddingSearchRequest.builder()
                        .queryEmbedding(queryEmbedding)
                        .maxResults(maxResults)
                        .minScore(minScore)
                        .build());

        return FactExpiry.dropExpired(results.matches(), Instant.now()).stream()
                .map(EmbeddingMatch::embedded)
                .map(TextSegment::text)
                .toList();
    }

    @Override
    public List<String> searchBySource(String query, String source, int maxResults, double minScore) {
        Embedding queryEmbedding = embeddingModel.embed(query).content();
        EmbeddingSearchResult<TextSegment> results = embeddingStore.search(
                EmbeddingSearchRequest.builder()
                        .queryEmbedding(queryEmbedding)
                        .maxResults(maxResults)
                        .minScore(minScore)
                        .filter(metadataKey("source").isEqualTo(source))
                        .build());

        return FactExpiry.dropExpired(results.matches(), Instant.now()).stream()
                .map(EmbeddingMatch::embedded)
                .map(TextSegment::text)
                .toList();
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
    public long purgeNearDuplicates(double maxCosineDistance, BiPredicate<String, String> sameFact) {
        return reviewDuplicates(maxCosineDistance, DuplicateReview.unlimited(sameFact));
    }

    @Override
    public long reviewDuplicates(double maxCosineDistance, DuplicateReview review) {
        return NearDuplicatePurge.run(embeddingRepository, maxCosineDistance, review);
    }

    @Override
    public long purgeBySource(String source) {
        return embeddingRepository.deleteBySource(source);
    }

    @Override
    public long purgeExpired(Instant now) {
        return embeddingRepository.deleteExpired(now.toEpochMilli());
    }

    @Override
    public long purgeAll() {
        return embeddingRepository.deleteAll();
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
        writeProbe.verify(PgWriteProbe.Table.EMBEDDINGS);
    }
}
