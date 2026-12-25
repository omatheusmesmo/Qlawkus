package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.LocalDate;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;

/**
 * Postgres-backed {@link EpisodicStore}, active when {@code qlawkus.cognition.backend=pgvector}. Journals are rows in the
 * {@code Journal} table; chosen at boot by {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(PgEpisodicStore.class)
public class PgEpisodicStore implements EpisodicStore {

    private final PgWriteProbe writeProbe;
    private final JournalRepository journals;

    @Inject
    public PgEpisodicStore(PgWriteProbe writeProbe, JournalRepository journals) {
        this.writeProbe = writeProbe;
        this.journals = journals;
    }

    @Override
    public boolean existsForDate(LocalDate date) {
        return journals.existsForDate(date);
    }

    @Override
    public void storeEpisode(LocalDate date, String summary, int messageCount) {
        journals.store(date, summary, messageCount);
    }

    @Override
    public List<JournalSummary> listJournals() {
        return journals.listJournals();
    }

    @Override
    public boolean deleteForDate(LocalDate date) {
        return journals.deleteForDate(date);
    }

    @Override
    public long count() {
        return journals.count();
    }

    @Override
    public long purgeAll() {
        return journals.deleteAll();
    }

    @Override
    public void verifyWritable() {
        writeProbe.verify(PgWriteProbe.Table.JOURNAL);
    }
}
