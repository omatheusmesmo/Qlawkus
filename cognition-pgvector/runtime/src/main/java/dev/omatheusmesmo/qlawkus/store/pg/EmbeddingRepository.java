package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;

@ApplicationScoped
public class EmbeddingRepository {

    private static final String FACT_KEY = "COALESCE(metadata->>'factHash', CAST(embedding_id AS text))";

    @Inject
    Instance<EntityManager> entityManagers;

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
     * The facts {@link #listFactTexts} lists, each with its source, origin and expiry. Every segment of a fact
     * carries the same metadata, so segment 0 speaks for the whole fact. An expiry that is not a number reads as none.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<FactView> listFacts(int limit) {
        List<Object[]> rows = entityManagers.get().createNativeQuery(
                "SELECT COALESCE(metadata->>'factText', text), metadata->>'source', metadata->>'origin', "
                        + "metadata->>'valid_until' FROM embeddings "
                        + "WHERE metadata->>'source' IN ('remember-tool','semantic-extractor') "
                        + "AND COALESCE(metadata->>'chunkIndex', '0') = '0' "
                        + "ORDER BY embedding_id LIMIT ?1")
                .setParameter(1, limit)
                .getResultList();
        return rows.stream()
                .map(row -> new FactView((String) row[0], (String) row[1], (String) row[2], validUntil((String) row[3])))
                .toList();
    }

    private static Instant validUntil(String stored) {
        return stored == null ? null : FactExpiry.validUntil(Map.of(FactExpiry.KEY, stored)).orElse(null);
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

    @Transactional
    public boolean existsByContentHash(String hash) {
        Object result = entityManagers.get().createNativeQuery(
                "SELECT EXISTS(SELECT 1 FROM embeddings WHERE content_hash = ?1)")
                .setParameter(1, hash)
                .getSingleResult();
        return switch (result) {
            case Boolean b -> b;
            case Number n -> n.intValue() != 0;
            default -> false;
        };
    }

    public static String md5(String text) {
        try {
            var digest = MessageDigest.getInstance("MD5");
            var bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (Exception e) {
            throw new RuntimeException("MD5 algorithm not available", e);
        }
    }
}
