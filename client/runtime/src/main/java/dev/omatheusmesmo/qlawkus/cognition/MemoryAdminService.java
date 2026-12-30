package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.dto.MemorySummary;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.logging.Log;

/**
 * Backend-agnostic admin facade over the cognition stores. It injects only the SPIs
 * ({@link FactStore}, {@link EpisodicStore}, {@link WorkingMemoryStore}), so it carries no
 * transaction or JTA coupling: each store owns its own transaction boundary (the Postgres backends
 * are {@code @Transactional} internally; the markdown backends need none). This keeps the client
 * runtime free of a transaction manager for the database-free distribution.
 */
@ApplicationScoped
public class MemoryAdminService {

    private static final Pattern FACT_ID = Pattern.compile("[0-9a-f]{64}");

    private static final List<String> RECORDS = List.of(MemorySource.EPISODIC_CONSOLIDATOR.value(),
            MemorySource.TRANSCRIPT.value());

    private final FactStore factStore;
    private final EpisodicStore episodicStore;
    private final WorkingMemoryStore workingMemoryStore;
    private final FeedbackStore feedbackStore;

    @Inject
    public MemoryAdminService(FactStore factStore, EpisodicStore episodicStore, WorkingMemoryStore workingMemoryStore,
            FeedbackStore feedbackStore) {
        this.factStore = factStore;
        this.episodicStore = episodicStore;
        this.workingMemoryStore = workingMemoryStore;
        this.feedbackStore = feedbackStore;
    }

    public MemorySummary getMemorySummary() {
        List<String> sources = factStore.listSources();
        long journalCount = episodicStore.count();
        long chatMessageCount = workingMemoryStore.count();
        return new MemorySummary(sources, journalCount, chatMessageCount);
    }

    public List<JournalSummary> listJournals() {
        return episodicStore.listJournals();
    }

    public FactPage listFacts(FactQuery query) {
        return factStore.list(query);
    }

    public Optional<FactView> fact(String id) {
        return isFactId(id) ? factStore.get(id) : Optional.empty();
    }

    /**
     * Forgets one fact. A journal of a day is a fact too, and it goes with the entry it was made from, which would
     * otherwise be made searchable again.
     */
    public boolean deleteFact(String id) {
        if (!isFactId(id)) {
            return false;
        }
        List<JournalSummary> journals = episodicStore.listJournals().stream()
                .filter(journal -> journal.summary() != null && FactChunker.factId(journal.summary()).equals(id)).toList();
        journals.forEach(journal -> episodicStore.deleteForDate(journal.date()));
        boolean deleted = factStore.delete(id) || !journals.isEmpty();
        if (deleted) {
            Log.infof("Deleted fact %s", id);
        }
        return deleted;
    }

    /**
     * Gives one fact another text. A journal or a transcript stays as it is: it is a record of what happened, and a
     * journal would come back from the entry of its day.
     *
     * @throws IllegalArgumentException for a text no fact can have
     * @throws RuntimeException when the text could not be embedded or stored; the fact is still there
     */
    public FactUpdate updateFact(String id, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("A fact cannot be empty");
        }
        if (content.strip().length() > FactStore.MAX_FACT_CHARS) {
            throw new IllegalArgumentException("A fact has at most " + FactStore.MAX_FACT_CHARS + " characters");
        }
        Optional<FactView> stored = fact(id);
        if (stored.isEmpty()) {
            return new FactUpdate.NotFound();
        }
        if (isRecord(stored.get())) {
            return new FactUpdate.Uncorrectable();
        }
        FactUpdate update = factStore.update(id, content);
        if (update instanceof FactUpdate.Updated(FactView corrected)) {
            Log.infof("Corrected fact %s, which is now %s", id, corrected.id());
        }
        return update;
    }

    /** Whether the fact is the journal of a day or a message, which nobody corrects. */
    public static boolean isRecord(FactView fact) {
        return fact.source() != null && RECORDS.contains(fact.source());
    }

    /** Whether the text has the form of an id of a fact, stored or not. */
    public static boolean isFactId(String id) {
        return FACT_ID.matcher(id).matches();
    }

    public long purgeEmbeddingsBySource(String source) {
        long deleted = factStore.purgeBySource(source);
        Log.infof("Purged %d embeddings with source=%s", deleted, source);
        return deleted;
    }

    public long purgeJournals() {
        factStore.purgeBySource(MemorySource.EPISODIC_CONSOLIDATOR.value());
        long deleted = episodicStore.purgeAll();
        Log.infof("Purged %d journals", deleted);
        return deleted;
    }

    public void purgeAllMemory() {
        long embeddings = factStore.purgeAll();
        episodicStore.purgeAll();
        workingMemoryStore.purgeAll();
        feedbackStore.purgeAll();
        Log.infof("Purged all memory: %d embeddings, journals, chat messages, feedback", embeddings);
    }
}
