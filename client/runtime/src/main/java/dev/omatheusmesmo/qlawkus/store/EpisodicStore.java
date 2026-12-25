package dev.omatheusmesmo.qlawkus.store;

import java.time.LocalDate;
import java.util.List;

import dev.omatheusmesmo.qlawkus.dto.JournalSummary;

public interface EpisodicStore {

    boolean existsForDate(LocalDate date);

    void storeEpisode(LocalDate date, String summary, int messageCount);

    List<JournalSummary> listJournals();

    /**
     * Removes the journal of {@code date}, so the day can be summarized again; false when there was none. Used to
     * replace an entry that holds an error instead of a summary.
     */
    boolean deleteForDate(LocalDate date);

    long count();

    long purgeAll();

    /**
     * Proves this store could persist a change right now, without changing anything, because readiness
     * calls it on every poll. Throws when a write would fail: a read-only volume, a root owned by
     * another uid, a read-only database session, or a missing table privilege.
     */
    void verifyWritable();
}
