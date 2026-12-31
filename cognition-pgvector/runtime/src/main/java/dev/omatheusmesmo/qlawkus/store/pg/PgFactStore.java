package dev.omatheusmesmo.qlawkus.store.pg;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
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
    private final FactWriter writer;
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
        this.backfill = backfill;
        this.writer = new FactWriter(embeddingModel, embeddingStore, embeddingRepository, meters, backfill);
    }

    @PostConstruct
    void init() {
        chunker = new FactChunker(agentConfig.facts().chunkMaxChars(),
                agentConfig.facts().chunkOverlapChars());
    }

    @Override
    public void store(String text, Map<String, Object> metadata) {
        String content = text.strip();
        writer.write(content, chunker.chunk(content, stringify(metadata)), () -> {
        });
    }

    @Override
    public void keep(String text, Map<String, Object> metadata) {
        String content = text.strip();
        writer.keep(content, chunker.chunk(content, stringify(metadata)), () -> {
        });
    }

    private static Map<String, String> stringify(Map<String, Object> metadata) {
        Map<String, String> out = new LinkedHashMap<>();
        metadata.forEach((key, value) -> out.put(key, value == null ? "" : value.toString()));
        return out;
    }

    @Override
    public long indexMissing() {
        return backfill == null ? 0 : backfill.reembedIfMissing();
    }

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

    private List<TextSegment> unexpired(EmbeddingSearchRequest request) {
        return FactExpiry.dropExpired(embeddingStore.search(request).matches(), Instant.now()).stream()
                .map(EmbeddingMatch::embedded).toList();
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
        return writer.delete(id, () -> false);
    }

    @Override
    public List<TextSegment> waitingFacts(int limit) {
        return backfill != null && backfill.mayBeMissing() ? embeddingRepository.waitingFacts(limit) : List.of();
    }

    @Override
    public FactUpdate update(String id, String text) {
        return writer.replace(id, text, chunker, (content, metadata) -> FactWriter.FileSwap.NONE);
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
