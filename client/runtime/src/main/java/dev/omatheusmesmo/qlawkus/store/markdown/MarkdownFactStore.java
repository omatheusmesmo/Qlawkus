package dev.omatheusmesmo.qlawkus.store.markdown;

import tools.jackson.databind.ObjectMapper;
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
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import io.quarkus.arc.DefaultBean;
import io.quarkus.logging.Log;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

/**
 * Markdown-backed {@link FactStore}, active when {@code qlawkus.cognition.backend=markdown}. Facts
 * are {@code .md} files (the source of truth) under {@code qlawkus.agent.facts.root}; an in-process
 * {@link InMemoryEmbeddingStore} holds their embeddings for query-relevant retrieval (top-K), with
 * a sibling JSON cache so restarts only re-embed changed facts. No database is used. The same
 * embedding store is read by {@code ActiveMemoryAugmentor}, so recall stays on the RAG seam exactly
 * like the pgvector backend - retrieved, not dumped.
 *
 * <p>A fact whose content exceeds the embedding model's token limit is split into overlapping
 * segments by {@link FactChunker}; each segment is embedded under the entry id
 * {@code <factHash>#<chunkIndex>}, so one {@code .md} file maps to N in-memory vectors. This keeps
 * {@code load()} from crashing on an oversized fact (it is a {@code @PostConstruct}) and mirrors the
 * pgvector backend's chunking.
 */
@ApplicationScoped
@DefaultBean
public class MarkdownFactStore implements FactStore {

  private final MarkdownFactFiles files;
  private final EmbeddingModel embeddingModel;
  private final FactChunker chunker;
  private final AgentMeters meters;
  private final InMemoryEmbeddingStore<TextSegment> store = new InMemoryEmbeddingStore<>();
  private final Set<String> indexedFactIds = ConcurrentHashMap.newKeySet();
  private final Set<String> unindexedFactIds = ConcurrentHashMap.newKeySet();
  private final Set<String> refusedFactIds = ConcurrentHashMap.newKeySet();
  private volatile boolean indexing;
  private volatile String lastFailure;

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
   * Rebuilds the in-process embedding index from the {@code .md} files, re-embedding only segments
   * absent from the JSON cache. Runs automatically as the CDI {@code @PostConstruct}; also callable
   * directly when the store is constructed outside the container (tests).
   *
   * <p>A fact whose embedding fails is skipped whole, with a warning, instead of failing the load: a
   * {@code @PostConstruct} that throws leaves every caller of the fact store failing, and an embedding
   * model change re-embeds every fact here at once. The skipped fact was never cached, so the next
   * boot retries it.
   */
  @PostConstruct
  public void load() {
    indexing = true;
    indexedFactIds.clear();
    unindexedFactIds.clear();
    refusedFactIds.clear();
    lastFailure = null;
    try {
      Map<String, float[]> cache = files.loadCache();
      Map<String, float[]> refreshed = new LinkedHashMap<>();
      boolean changed = false;
      for (MarkdownFactFiles.FactRecord fact : files.loadAll()) {
        List<Map.Entry<FactChunker.Chunk, Embedding>> embedded = new ArrayList<>();
        try {
          for (FactChunker.Chunk chunk : chunker.chunk(fact.content(), fact.metadata())) {
            float[] vector = cache.get(entryId(fact.id(), chunk));
            if (vector != null) {
              embedded.add(Map.entry(chunk, Embedding.from(vector)));
            } else {
              embedded.add(Map.entry(chunk, embeddingModel.embed(chunk.text()).content()));
              changed = true;
            }
          }
        } catch (RuntimeException e) {
          Log.warnf(e, "Could not embed fact %s; it is not retrievable until the next boot", fact.id());
          unindexedFactIds.add(fact.id());
          lastFailure = Problems.describe(e);
          if (e instanceof InvalidRequestException) {
            refusedFactIds.add(fact.id());
          }
          continue;
        }
        for (Map.Entry<FactChunker.Chunk, Embedding> entry : embedded) {
          FactChunker.Chunk chunk = entry.getKey();
          String entryId = entryId(fact.id(), chunk);
          refreshed.put(entryId, entry.getValue().vector());
          store.add(entryId, entry.getValue(), segment(chunk.text(), chunk.metadata()));
        }
        indexedFactIds.add(fact.id());
      }
      if (changed || refreshed.size() != cache.size() || files.cacheHasDecimalVectors()) {
        files.saveCache(refreshed);
      }
      Log.infof("Markdown fact store loaded %d segments", refreshed.size());
    } finally {
      indexing = false;
    }
  }

  @Override
  public void store(String content, Map<String, Object> metadata) {
    String id = FactChunker.factHash(content);
    if (files.exists(id)) {
      Log.debugf("Fact already exists, skipping: %s", id);
      return;
    }
    Map<String, String> stringMetadata = stringify(metadata);
    files.write(id, content, stringMetadata);
    try {
      List<FactChunker.Chunk> chunks = chunker.chunk(content, stringMetadata);
      Map<String, float[]> vectors = new LinkedHashMap<>();
      meters.embedFact(chunks.size(), () -> {
        for (FactChunker.Chunk chunk : chunks) {
          String entryId = entryId(id, chunk);
          Embedding embedding = embeddingModel.embed(chunk.text()).content();
          store.add(entryId, embedding, segment(chunk.text(), chunk.metadata()));
          vectors.put(entryId, embedding.vector());
        }
      });
      addToCache(vectors);
      unindexedFactIds.remove(id);
      refusedFactIds.remove(id);
      indexedFactIds.add(id);
    } catch (RuntimeException e) {
      unindexedFactIds.add(id);
      lastFailure = Problems.describe(e);
      if (e instanceof InvalidRequestException) {
        refusedFactIds.add(id);
      } else {
        refusedFactIds.remove(id);
      }
      throw e;
    }
  }

  @Override
  public List<String> search(String query, int maxResults, double minScore) {
    return texts(EmbeddingSearchRequest.builder()
        .queryEmbedding(embeddingModel.embed(query).content())
        .maxResults(maxResults)
        .minScore(minScore)
        .build());
  }

  @Override
  public List<String> searchBySource(String query, String source, int maxResults, double minScore) {
    return texts(EmbeddingSearchRequest.builder()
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
    if (limit <= 0) return List.of();
    record DatedFact(Instant saved, MarkdownFactFiles.FactRecord fact) {}
    return files.loadAll().stream()
        .filter(fact -> {
          String source = fact.metadata().get("source");
          return MemorySource.REMEMBER_TOOL.value().equals(source)
              || MemorySource.SEMANTIC_EXTRACTOR.value().equals(source);
        })
        .map(fact -> new DatedFact(savedAt(fact.metadata()), fact))
        .sorted(Comparator.comparing(DatedFact::saved).reversed().thenComparing(item -> item.fact().id()))
        .limit(limit)
        .map(DatedFact::fact)
        .map(fact -> new FactView(fact.content(), fact.metadata().get("source"), fact.metadata().get(FactOrigin.KEY),
            FactExpiry.validUntil(fact.metadata()).orElse(null)))
        .toList();
  }

  private static Instant savedAt(Map<String, String> metadata) {
    String saved = metadata.getOrDefault("createdAt", metadata.get("stored_at"));
    try {
      return saved == null ? Instant.MIN : Instant.parse(saved);
    } catch (DateTimeParseException ignored) {
      return Instant.MIN;
    }
  }

  @Override
  public long purgeNearDuplicates(double maxCosineDistance, BiPredicate<String, String> sameFact) {
    List<MarkdownFactFiles.FactRecord> facts = files.loadAll();
    Map<String, float[]> cache = files.loadCache();
    List<String> toRemove = new ArrayList<>();
    for (int i = 0; i < facts.size(); i++) {
      String idA = facts.get(i).id();
      if (toRemove.contains(idA)) {
        continue;
      }
      float[] a = cache.get(entryId(idA, 0));
      if (a == null) {
        continue;
      }
      for (int j = i + 1; j < facts.size(); j++) {
        String idB = facts.get(j).id();
        if (toRemove.contains(idB)) {
          continue;
        }
        float[] b = cache.get(entryId(idB, 0));
        if (b != null && cosineDistance(a, b) < maxCosineDistance
            && sameFact.test(facts.get(i).content(), facts.get(j).content())) {
          toRemove.add(idB);
        }
      }
    }
    removeFacts(toRemove);
    return toRemove.size();
  }

  private record Pair(DuplicateReview.Position position, String kept, String candidate) {}

  @Override
  public long reviewDuplicates(double maxCosineDistance, DuplicateReview review) {
    var facts = files.loadAll();
    if (facts.size() < 2) return 0;
    facts.sort(Comparator.comparing(MarkdownFactFiles.FactRecord::id));
    Map<String, float[]> cache = files.loadCache();
    var nearest = new PriorityQueue<>(Comparator.comparing(Pair::position).reversed());
    long eligible = 0;
    for (int i = 0; i < facts.size(); i++) {
      var kept = facts.get(i);
      float[] a = cache.get(entryId(kept.id(), 0));
      if (a == null) continue;
      for (int j = i + 1; j < facts.size(); j++) {
        var candidate = facts.get(j);
        float[] b = cache.get(entryId(candidate.id(), 0));
        if (b == null) continue;
        double distance = cosineDistance(a, b);
        if (!(distance < maxCosineDistance)) continue;
        var position = new DuplicateReview.Position(distance, kept.id(), candidate.id());
        if (position.compareTo(review.after()) <= 0) continue;
        eligible++;
        if (nearest.size() == review.limit()) {
          if (position.compareTo(nearest.element().position()) >= 0) continue;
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
    if (!nearest.isEmpty()) review.finishPage(nearest.element().position(), eligible - nearest.size());
    removeFacts(toRemove);
    return toRemove.size();
  }

  private static double cosineDistance(float[] a, float[] b) {
    double dot = 0;
    double normA = 0;
    double normB = 0;
    int len = Math.min(a.length, b.length);
    for (int i = 0; i < len; i++) {
      dot += a[i] * b[i];
      normA += a[i] * a[i];
      normB += b[i] * b[i];
    }
    if (normA == 0 || normB == 0) {
      return 1.0;
    }
    return 1.0 - (dot / (Math.sqrt(normA) * Math.sqrt(normB)));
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
  public long purgeAll() {
    List<MarkdownFactFiles.FactRecord> all = files.loadAll();
    all.forEach(fact -> files.delete(fact.id()));
    store.removeAll();
    updateCache(Map::clear);
    indexedFactIds.clear();
    unindexedFactIds.clear();
    refusedFactIds.clear();
    lastFailure = null;
    return all.size();
  }

  @Override
  public IndexStatus indexStatus() {
    long indexed = indexedFactIds.size();
    long unindexed = unindexedFactIds.size();
    boolean empty = unindexed == 0;
    return new IndexStatus(indexed + unindexed, indexed, unindexed, indexing,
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

  /** Takes the lock of {@link #updateCache}, which would otherwise drop a vector added while it runs. */
  private synchronized void addToCache(Map<String, float[]> vectors) {
    files.addToCache(vectors);
  }

  /** Deletes the {@code .md} files and drops every segment (all {@code <id>#*} entries) they own. */
  private void removeFacts(Collection<String> factIds) {
    if (factIds.isEmpty()) {
      return;
    }
    factIds.forEach(files::delete);
    indexedFactIds.removeAll(factIds);
    unindexedFactIds.removeAll(factIds);
    refusedFactIds.removeAll(factIds);
    if (unindexedFactIds.isEmpty()) {
      lastFailure = null;
    }
    updateCache(cache -> {
      List<String> entryIds = cache.keySet().stream().filter(k -> belongsTo(k, factIds)).toList();
      store.removeAll(entryIds);
      entryIds.forEach(cache::remove);
    });
  }

  private static boolean belongsTo(String entryId, Collection<String> factIds) {
    int hash = entryId.indexOf('#');
    return factIds.contains(hash < 0 ? entryId : entryId.substring(0, hash));
  }

  private static String entryId(String factId, FactChunker.Chunk chunk) {
    return factId + "#" + chunk.metadata().get(FactChunker.CHUNK_INDEX);
  }

  private static String entryId(String factId, int chunkIndex) {
    return factId + "#" + chunkIndex;
  }

  private List<String> texts(EmbeddingSearchRequest request) {
    EmbeddingSearchResult<TextSegment> result = store.search(request);
    return FactExpiry.dropExpired(result.matches(), Instant.now()).stream()
        .map(EmbeddingMatch::embedded).map(TextSegment::text).toList();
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
