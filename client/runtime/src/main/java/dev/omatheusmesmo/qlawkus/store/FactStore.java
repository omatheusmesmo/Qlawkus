package dev.omatheusmesmo.qlawkus.store;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;

public interface FactStore {

    /** The metadata key with the instant a fact was saved. A fact of an earlier release may not have it. */
    String STORED_AT = "stored_at";

    /** The longest text a fact can be corrected to. */
    int MAX_FACT_CHARS = 4_000;

    /**
     * The embedding index this store writes facts into, which active memory retrieves from. Exposing
     * it through the SPI ties recall to the selected backend: whatever {@code FactStore} the build
     * resolves, recall reads the index that store writes, never a sibling backend's.
     */
    EmbeddingStore<TextSegment> embeddingStore();

    /**
     * Stores the content with its embedding. Idempotent on identical content (deduplicated by hash).
     * When only the embedding fails the fact is kept without it, counted in {@link #indexStatus} and
     * left to {@link #indexMissing}. Propagates a {@link RuntimeException} when the fact could not be
     * kept, so callers can report it instead of assuming success; best-effort callers should catch it.
     */
    void store(String content, Map<String, Object> metadata);

    /**
     * Like {@link #store}, but it asks nothing of the model and leaves the embedding to {@link #indexMissing}, so that many
     * facts can be saved at once in a time that does not depend on the model.
     */
    void keep(String content, Map<String, Object> metadata);

    /**
     * Computes the embeddings that {@link #store} could not and those {@link #keep} left, and returns how many facts or
     * segments
     * got theirs. It asks nothing of the model or the database while nothing is known to be missing, and
     * stops at the first sign that the model is still down, so it can be called every few minutes.
     */
    long indexMissing();

    /**
     * The facts closest to the query, each with the metadata it was saved with, so a caller can tell which of two that
     * disagree is the latest ({@link #STORED_AT}). An expired one is left out.
     */
    List<TextSegment> searchFacts(String query, int maxResults, double minScore);

    /** The texts of {@link #searchFacts}. */
    default List<String> search(String query, int maxResults, double minScore) {
        return searchFacts(query, maxResults, minScore).stream().map(TextSegment::text).toList();
    }

    /** Like {@link #searchFacts} but restricted to embeddings whose {@code source} metadata matches. */
    List<TextSegment> searchFactsBySource(String query, String source, int maxResults, double minScore);

    /** The texts of {@link #searchFactsBySource}. */
    default List<String> searchBySource(String query, String source, int maxResults, double minScore) {
        return searchFactsBySource(query, source, maxResults, minScore).stream().map(TextSegment::text).toList();
    }

    List<String> listSources();

    /**
     * Texts of curated user facts ({@code remember-tool} + {@code semantic-extractor}), newest-leaning,
     * capped at {@code limit}. Used by profile curation. Excludes transcripts and journals.
     */
    List<String> listFactTexts(int limit);

    /**
     * The same facts as {@link #listFactTexts}, each with its source, origin and expiry, for the owner's review.
     * A fact written before origin and expiry existed has neither.
     */
    List<FactView> listFacts(int limit);

    /** The stored facts of every source the query asks for, expired ones included, read without the embedding model. */
    FactPage list(FactQuery query);

    /** What {@link #list} would page through without a filter, in one read. */
    List<FactView> listAll();

    /**
     * Hands the archived messages of past conversations to the reader one by one, in the order of the scan, until there
     * is none left or the reader returns {@code false}. It asks nothing of the embedding model.
     */
    void transcripts(TranscriptScan scan, Predicate<TranscriptScan.Message> reader);

    /** The fact with this id ({@link FactChunker#factId}), whatever its source. */
    Optional<FactView> get(String id);

    /**
     * Removes one fact with everything it left in this store, also while it is still being embedded. Returns whether
     * there was something to remove. After a failure it can be asked again.
     */
    boolean delete(String id);

    /**
     * Gives a fact another text, and with it another id. The new text is embedded before anything is written, so when
     * the model does not answer the exception reaches the caller and the fact stays as it was. No failure on the way
     * leaves the fact in neither form.
     */
    FactUpdate update(String id, String text);

    /**
     * The same facts as {@link #listFactTexts}, newest first, whole and with the metadata they were saved with, read
     * without the embedding model. The caller drops the expired ones ({@link FactExpiry}).
     */
    List<TextSegment> newestFacts(int limit);

    /**
     * Those of {@link #newestFacts} that a search does not find, or not whole, because a vector of theirs is missing. It
     * reads nothing while nothing is known to be missing, so it can be asked on every turn.
     */
    List<TextSegment> waitingFacts(int limit);

    /**
     * Removes semantically near-duplicate facts, keeping one per cluster. The write-time hash dedup
     * only catches byte-identical facts; this catches reworded variants by cosine distance
     * ({@code maxCosineDistance = 1 - similarity}). Returns how many were removed.
     */
    default long purgeNearDuplicates(double maxCosineDistance) {
        return purgeNearDuplicates(maxCosineDistance, (kept, candidate) -> true);
    }

    /**
     * Like {@link #purgeNearDuplicates(double)}, but a close pair is removed only when
     * {@code sameFact} confirms the candidate restates the kept fact, since two facts can be close
     * because one corrects the other. A pair the judge declines stays; a judge that throws aborts the
     * purge, so callers wrap it in a fail-safe policy.
     *
     * @param sameFact called with the fact that stays, then the fact that would be removed
     */
    long purgeNearDuplicates(double maxCosineDistance, BiPredicate<String, String> sameFact);

    default long reviewDuplicates(double maxCosineDistance, DuplicateReview review) {
        return purgeNearDuplicates(maxCosineDistance, review::sameFact);
    }

    long purgeBySource(String source);

    /**
     * Removes every fact whose {@code valid_until} metadata ({@link FactExpiry}) is at or before {@code now}, and
     * returns how many went. A fact with no value, or one that cannot be read, never expires. Every backend must
     * implement it: a silent no-op would leave expired facts recalled as true.
     */
    long purgeExpired(Instant now);

    long purgeAll();

    /** Snapshot of stored facts against indexed vectors, read without scanning files. */
    record IndexStatus(long total, long indexed, long unindexed, boolean indexing, long refused, String lastFailure) {

        public static final IndexStatus EMPTY = new IndexStatus(0, 0, 0, false, 0, null);
    }

    /** Current indexing status of stored facts. */
    default IndexStatus indexStatus() {
        return IndexStatus.EMPTY;
    }

    /**
     * Proves this store could persist a change right now, without changing anything, because readiness
     * calls it on every poll. Throws when a write would fail: a read-only volume, a root owned by
     * another uid, a read-only database session, or a missing table privilege.
     */
    void verifyWritable();
}
