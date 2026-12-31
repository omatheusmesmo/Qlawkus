package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactListing;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.TranscriptScan;

@ApplicationScoped
public class EmbeddingRepository {

    private static final String FACT_KEY = "COALESCE(metadata->>'factHash', CAST(embedding_id AS text))";
    private static final String FIRST_SEGMENT = "COALESCE(metadata->>'chunkIndex', '0') = '0'";
    private static final List<String> FACT_METADATA = List.of("source", FactOrigin.KEY, FactStore.STORED_AT,
            FactListing.CREATED_AT, FactExpiry.KEY);
    private static final String FACT_COLUMNS = FACT_KEY + ", COALESCE(metadata->>'factText', text), "
            + "metadata->>'source', metadata->>'" + FactOrigin.KEY + "', metadata->>'" + FactStore.STORED_AT
            + "', metadata->>'" + FactListing.CREATED_AT + "', metadata->>'" + FactExpiry.KEY + "'";
    private static final String WHOLE_FACTS = "SELECT COALESCE(metadata->>'factText', text), metadata->>'source', "
            + "metadata->>'stored_at', metadata->>'valid_until', metadata->>'origin' FROM embeddings "
            + "WHERE metadata->>'source' IN ('remember-tool','semantic-extractor') "
            + "AND " + FIRST_SEGMENT + " ";
    private static final String NEWEST_FIRST = "ORDER BY metadata->>'stored_at' DESC NULLS LAST, embedding_id LIMIT ?1";

    /** The dates are compared sign by sign, as the files compare them, and not by the locale of the database. */
    private static final String SAID_AT = "COALESCE(substring(metadata->>'" + FactStore.STORED_AT + "' from '"
            + TranscriptScan.DATE + "'), substring(metadata->>'" + FactListing.CREATED_AT + "' from '"
            + TranscriptScan.DATE + "'), '') COLLATE \"C\"";
    private static final String SORTED_AT = "rtrim(" + SAID_AT + ", 'Z')";
    private static final String MESSAGE_KEY = "(" + FACT_KEY + ") COLLATE \"C\"";
    private static final int MESSAGES_AT_ONCE = 1_000;

    private final Instance<EntityManager> entityManagers;

    @Inject
    public EmbeddingRepository(Instance<EntityManager> entityManagers) {
        this.entityManagers = entityManagers;
    }

    @Transactional
    public List<String> listSources() {
        return entityManagers.get().createNativeQuery(
                "SELECT DISTINCT metadata->>'source' FROM embeddings WHERE metadata IS NOT NULL")
                .getResultList();
    }

    /** Row totals in {@code embeddings}, read in one query without scanning text or vectors. */
    public record EmbeddingCounts(long total, long indexed, long unindexed) {
    }

    @Transactional
    public EmbeddingCounts counts() {
        Object[] row = (Object[]) entityManagers.get().createNativeQuery(
                "SELECT COUNT(*), COUNT(embedding), COUNT(*) - COUNT(embedding) FROM embeddings")
                .getSingleResult();
        if (row == null) {
            return new EmbeddingCounts(0, 0, 0);
        }
        return new EmbeddingCounts(((Number) row[0]).longValue(), ((Number) row[1]).longValue(),
                ((Number) row[2]).longValue());
    }

    @Transactional
    public long countBySource(String source) {
        Object result = entityManagers.get().createNativeQuery(
                "SELECT COUNT(*) FROM embeddings WHERE metadata->>'source' = ?1")
                .setParameter(1, source)
                .getSingleResult();
        return result != null ? ((Number) result).longValue() : 0;
    }

    @Transactional
    public long deleteBySource(String source) {
        return entityManagers.get().createNativeQuery(
                "DELETE FROM embeddings WHERE metadata->>'source' = ?1")
                .setParameter(1, source)
                .executeUpdate();
    }

    @Transactional
    public long deleteExpired(long nowMillis) {
        return entityManagers.get().createNativeQuery(
                "DELETE FROM embeddings WHERE CASE WHEN metadata->>'valid_until' ~ '^[0-9]{1,18}$' "
                        + "THEN (metadata->>'valid_until')::bigint END <= ?1")
                .setParameter(1, nowMillis)
                .executeUpdate();
    }

    @Transactional
    public long deleteAll() {
        return entityManagers.get().createNativeQuery("DELETE FROM embeddings")
                .executeUpdate();
    }

    /**
     * Two facts with a segment pair within the cosine distance asked for. A fact is the rows sharing a
     * {@code factHash} (a row without one is a fact of its own); {@code keptText} is the whole fact of
     * the fact holding the lower row id, and {@code candidateText} the whole fact of the other.
     */
    public record NearPair(String keptFact, String candidateFact, String keptText, String candidateText) {
    }

    /**
     * Every pair of facts with a segment closer than {@code maxCosineDistance} ({@code 1 - similarity}),
     * ordered by candidate so a caller sees all the pairs of one fact together. Segments of the same
     * fact are never paired: overlapping segments are close by construction. The exact-hash dedup at
     * write time misses reworded variants ("User's name is Matheus" vs "The user is named Matheus");
     * distance nominates them here, and the caller decides which nominee really is a rewording.
     */
    @Transactional
    public List<NearPair> nearDuplicatePairs(double maxCosineDistance) {
        return nearest(maxCosineDistance, DuplicateReview.Position.START, Integer.MAX_VALUE).stream()
                .map(RankedPair::pair)
                .sorted(Comparator.comparing(NearPair::candidateFact).thenComparing(NearPair::keptFact))
                .toList();
    }

    public record RankedPair(NearPair pair, DuplicateReview.Position position, long total) {
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public List<RankedPair> nearest(double maxCosineDistance, DuplicateReview.Position after, int limit) {
        List<Object[]> rows = entityManagers.get().createNativeQuery(
                "WITH segments AS (SELECT embedding_id, embedding, text, metadata, " + FACT_KEY + " AS fact_key "
                        + "FROM embeddings), "
                        + "facts AS (SELECT DISTINCT ON (fact_key) fact_key, embedding_id, COALESCE(metadata->>'factText', text) AS fact_text "
                        + "FROM segments ORDER BY fact_key, COALESCE(metadata->>'chunkIndex', '0'), embedding_id), "
                        + "distances AS (SELECT a.fact_key AS first_key, b.fact_key AS second_key, "
                        + "MIN(a.embedding <=> b.embedding) AS distance FROM segments a "
                        + "JOIN segments b ON a.fact_key < b.fact_key WHERE (a.embedding <=> b.embedding) < ?1 "
                        + "GROUP BY a.fact_key, b.fact_key), "
                        + "pairs AS (SELECT distance, "
                        + "CASE WHEN a.embedding_id < b.embedding_id THEN first_key ELSE second_key END AS kept, "
                        + "CASE WHEN a.embedding_id < b.embedding_id THEN second_key ELSE first_key END AS candidate "
                        + "FROM distances JOIN facts a ON a.fact_key = first_key JOIN facts b ON b.fact_key = second_key), "
                        + "page AS (SELECT *, COUNT(*) OVER () AS total FROM pairs "
                        + "WHERE (distance, kept, candidate) > (?2, ?3, ?4) ORDER BY distance, kept, candidate LIMIT ?5) "
                        + "SELECT kept, candidate, a.fact_text, b.fact_text, distance, total FROM page "
                        + "JOIN facts a ON a.fact_key = kept JOIN facts b ON b.fact_key = candidate "
                        + "ORDER BY distance, kept, candidate")
                .setParameter(1, maxCosineDistance)
                .setParameter(2, after.distance())
                .setParameter(3, after.kept())
                .setParameter(4, after.candidate())
                .setParameter(5, limit)
                .getResultList();
        return rows.stream().map(r -> new RankedPair(
                new NearPair((String) r[0], (String) r[1], (String) r[2], (String) r[3]),
                new DuplicateReview.Position(((Number) r[4]).doubleValue(), (String) r[0], (String) r[1]),
                ((Number) r[5]).longValue())).toList();
    }

    /** Deletes every row of the given facts, so a fact never survives as a fragment of its segments. */
    @Transactional
    public long deleteFacts(Collection<String> factKeys) {
        if (factKeys.isEmpty()) {
            return 0;
        }
        return entityManagers.get().createNativeQuery("DELETE FROM embeddings WHERE " + FACT_KEY + " IN (:keys)")
                .setParameter("keys", factKeys)
                .executeUpdate();
    }

    /**
     * Texts of curated user facts (remember-tool + semantic-extractor), for profile curation. Facts
     * are stored as N segments; this returns the whole fact once (segment 0 carries the full
     * {@code factText}), never a fragment and never N duplicates.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<String> listFactTexts(int limit) {
        return entityManagers.get().createNativeQuery(
                "SELECT COALESCE(metadata->>'factText', text) FROM embeddings "
                        + "WHERE metadata->>'source' IN ('remember-tool','semantic-extractor') "
                        + "AND COALESCE(metadata->>'chunkIndex', '0') = '0' "
                        + "ORDER BY embedding_id LIMIT ?1")
                .setParameter(1, limit)
                .getResultList();
    }

    /**
     * The facts {@link #listFactTexts} lists, each with its source, origin and expiry. An expiry that is not a number
     * reads as none.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<FactView> listFacts(int limit) {
        return stored(entityManagers.get().createNativeQuery(
                "SELECT " + FACT_COLUMNS + " FROM embeddings "
                        + "WHERE metadata->>'source' IN ('remember-tool','semantic-extractor') "
                        + "AND " + FIRST_SEGMENT + " ORDER BY embedding_id LIMIT ?1")
                .setParameter(1, limit)
                .getResultList()).map(StoredFact::view).toList();
    }

    /** The facts of one source, or of every source but the transcripts when there is none. */
    @Transactional
    public List<FactView> factsFrom(String source) {
        return stored(entityManagers.get().createNativeQuery(
                "SELECT " + FACT_COLUMNS + " FROM embeddings WHERE " + FIRST_SEGMENT
                        + " AND (metadata->>'source' IS NOT DISTINCT FROM ?1) = ?2")
                .setParameter(1, source == null ? MemorySource.TRANSCRIPT.value() : source)
                .setParameter(2, source != null)
                .getResultList()).map(StoredFact::view).toList();
    }

    @Transactional
    public Optional<FactView> fact(String id) {
        return storedAs(id).map(StoredFact::view).findFirst();
    }

    /** Deletes every row of the fact, under each hash it was ever stored with. */
    @Transactional
    public boolean deleteFact(String id) {
        return deleteFacts(storedAs(id).map(StoredFact::key).toList()) > 0;
    }

    /** A whole fact with everything that is known about it. */
    public record WholeFact(FactView view, Map<String, String> metadata) {
    }

    @Transactional
    public Optional<WholeFact> wholeFact(String id) {
        return storedAs(id).findFirst().map(fact -> new WholeFact(fact.view(), metadata(fact.key())));
    }

    private Map<String, String> metadata(String key) {
        List<?> rows = entityManagers.get().createNativeQuery(
                "SELECT entry.key, entry.value FROM (SELECT metadata FROM embeddings WHERE " + FACT_KEY + " = ?1 AND "
                        + FIRST_SEGMENT + " ORDER BY embedding_id LIMIT 1) fact, jsonb_each_text(fact.metadata) entry")
                .setParameter(1, key)
                .getResultList();
        Map<String, String> metadata = new LinkedHashMap<>();
        rows.stream().map(Object[].class::cast).forEach(row -> metadata.put((String) row[0], (String) row[1]));
        return metadata;
    }

    /**
     * Puts the segments of another fact in the place of this one, both or neither. Returns whether the fact was still
     * there: when it was not, nothing is written.
     */
    @Transactional
    public boolean replaceFact(String id, List<FactChunker.Chunk> chunks, List<Embedding> vectors) {
        if (!deleteFact(id)) {
            return false;
        }
        for (int i = 0; i < chunks.size(); i++) {
            insert(chunks.get(i), VectorLiteral.of(vectors.get(i)));
        }
        return true;
    }

    private record StoredFact(String key, FactView view) {
    }

    /**
     * The rows that hold the fact with this id. The hash of a row is the id only when this release wrote it: up to
     * 0.11.2 it was an MD5 or missing, and it covered the space around the text.
     */
    private Stream<StoredFact> storedAs(String id) {
        return stored(entityManagers.get().createNativeQuery(
                "SELECT " + FACT_COLUMNS + " FROM embeddings WHERE " + FIRST_SEGMENT
                        + " AND (content_hash = ?1 OR content_hash IS NULL OR length(content_hash) <> 64 "
                        + "OR COALESCE(metadata->>'factText', text) ~ '^\\s|\\s$')")
                .setParameter(1, id)
                .getResultList()).filter(fact -> fact.view().id().equals(id));
    }

    /** Every segment of a fact carries the same metadata, so the first one speaks for the whole fact. */
    private static Stream<StoredFact> stored(List<?> rows) {
        return rows.stream().map(Object[].class::cast).map(row -> {
            Map<String, String> metadata = new HashMap<>();
            for (int i = 0; i < FACT_METADATA.size(); i++) {
                metadata.put(FACT_METADATA.get(i), (String) row[i + 2]);
            }
            return new StoredFact((String) row[0], FactListing.view((String) row[1], metadata));
        });
    }

    /** The segments of a fact whose vectors could not be computed; no search finds them until they have one. */
    @Transactional
    public void insertWithoutVectors(List<FactChunker.Chunk> chunks) {
        chunks.forEach(chunk -> insert(chunk, null));
    }

    private void insert(FactChunker.Chunk chunk, String vector) {
        String[] keys = chunk.metadata().keySet().toArray(String[]::new);
        String[] values = chunk.metadata().values().toArray(String[]::new);
        entityManagers.get().createNativeQuery("INSERT INTO embeddings (embedding_id, text, metadata, embedding) "
                + "VALUES (gen_random_uuid(), ?1, jsonb_object(CAST(?2 AS text[]), CAST(?3 AS text[])), CAST(?4 AS vector))")
                .setParameter(1, chunk.text())
                .setParameter(2, keys)
                .setParameter(3, values)
                .setParameter(4, vector)
                .executeUpdate();
    }

    /** The whole facts, newest first by the instant they were saved; one saved before that was recorded comes last. */
    @Transactional
    public List<TextSegment> newestFacts(int limit) {
        return wholeFacts(WHOLE_FACTS + NEWEST_FIRST, limit);
    }

    /** Those of {@link #newestFacts} with a vector missing in one of their segments. */
    @Transactional
    public List<TextSegment> waitingFacts(int limit) {
        return wholeFacts(WHOLE_FACTS + "AND (embedding IS NULL OR content_hash IN "
                + "(SELECT content_hash FROM embeddings WHERE embedding IS NULL)) " + NEWEST_FIRST, limit);
    }

    private List<TextSegment> wholeFacts(String query, int limit) {
        List<?> rows = entityManagers.get().createNativeQuery(query).setParameter(1, limit).getResultList();
        return rows.stream().map(Object[].class::cast).map(row -> {
            Metadata metadata = new Metadata().put("source", (String) row[1]);
            if (row[2] instanceof String storedAt) {
                metadata.put(FactStore.STORED_AT, storedAt);
            }
            if (row[3] instanceof String validUntil) {
                metadata.put(FactExpiry.KEY, validUntil);
            }
            if (row[4] instanceof String origin) {
                metadata.put(FactOrigin.KEY, origin);
            }
            return TextSegment.from((String) row[0], metadata);
        }).toList();
    }

    /** Reads a batch at a time, and holds no transaction while the reader works. */
    public void transcripts(TranscriptScan scan, Predicate<TranscriptScan.Message> reader) {
        TranscriptScan.Position reached = scan.after();
        List<TranscriptScan.Message> batch;
        do {
            batch = messages(scan, reached);
            if (!batch.stream().allMatch(reader)) {
                return;
            }
            reached = batch.isEmpty() ? null : batch.getLast().position();
        } while (batch.size() == MESSAGES_AT_ONCE);
    }

    @Transactional
    List<TranscriptScan.Message> messages(TranscriptScan scan, TranscriptScan.Position after) {
        Map<String, String> bounds = new LinkedHashMap<>();
        StringBuilder query = new StringBuilder("SELECT " + SAID_AT + ", " + MESSAGE_KEY
                + ", metadata->>'memoryId', metadata->>'" + FactOrigin.KEY + "', COALESCE(metadata->>'factText', text) "
                + "FROM embeddings WHERE " + FIRST_SEGMENT + " AND metadata->>'source' = '"
                + MemorySource.TRANSCRIPT.value() + "'");
        if (scan.ranged()) {
            query.append(" AND " + SAID_AT + " <> ''");
        }
        if (scan.from() != null) {
            query.append(" AND " + SORTED_AT + " >= :lowest");
            bounds.put("lowest", scan.lowest());
        }
        if (scan.before() != null) {
            query.append(" AND " + SORTED_AT + " < :highest");
            bounds.put("highest", scan.highest());
        }
        if (scan.session() != null) {
            query.append(" AND metadata->>'memoryId' = :session");
            bounds.put("session", scan.session());
        }
        String direction = scan.oldestFirst() ? "ASC" : "DESC";
        if (after != null) {
            query.append(" AND (" + SORTED_AT + ", " + MESSAGE_KEY + ") " + (scan.oldestFirst() ? ">" : "<") + " (:at, :key)");
            bounds.put("at", after.sorted());
            bounds.put("key", after.key());
        }
        query.append(" ORDER BY " + SORTED_AT + " " + direction + ", 2 " + direction);
        Query rows = entityManagers.get().createNativeQuery(query.toString()).setMaxResults(MESSAGES_AT_ONCE);
        bounds.forEach(rows::setParameter);
        return ((List<?>) rows.getResultList()).stream().map(Object[].class::cast)
                .map(row -> new TranscriptScan.Message(new TranscriptScan.Position((String) row[0], (String) row[1]),
                        (String) row[2], (String) row[3], (String) row[4]))
                .toList();
    }

    /** A stored fact in raw form, for reconciling/migrating pgvector facts back to markdown files. */
    public record FactRow(String text, String metadataJson) {
    }

    /**
     * Every stored fact (whole text + JSON metadata), one row per fact, used to mirror pgvector facts
     * back to files. Only segment 0 of each fact is returned, and its full {@code factText} is
     * reconstructed, so a chunked fact yields exactly one file (not one per segment).
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<FactRow> loadAllFacts() {
        List<Object[]> rows = entityManagers.get().createNativeQuery(
                "SELECT COALESCE(metadata->>'factText', text), metadata::text FROM embeddings "
                        + "WHERE COALESCE(metadata->>'chunkIndex', '0') = '0' ORDER BY embedding_id")
                .getResultList();
        return rows.stream()
                .map(r -> new FactRow((String) r[0], (String) r[1]))
                .toList();
    }

    /** Whether the fact is stored, under its SHA-256 or under the MD5 that releases up to 0.11.2 gave it. */
    @Transactional
    public boolean existsByContent(String content) {
        Object result = entityManagers.get().createNativeQuery(
                "SELECT EXISTS(SELECT 1 FROM embeddings WHERE content_hash IN (?1, md5(CAST(?2 AS text))))")
                .setParameter(1, FactChunker.factHash(content))
                .setParameter(2, content)
                .getSingleResult();
        return switch (result) {
            case Boolean b -> b;
            case Number n -> n.intValue() != 0;
            default -> false;
        };
    }
}
