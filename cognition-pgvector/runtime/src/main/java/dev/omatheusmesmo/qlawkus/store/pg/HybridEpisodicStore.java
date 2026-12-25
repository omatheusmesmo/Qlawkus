package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownEpisodicFiles;
import io.quarkus.logging.Log;

/**
 * Hybrid {@link EpisodicStore}, active when {@code qlawkus.cognition.backend=hybrid}. Journals are
 * written to dated {@code <date>.md} files (the editable, git-versionable source of truth) and
 * mirrored into the {@code Journal} table; reads run against the table so summaries carry real
 * database ids. Chosen at boot by {@link CognitionStoreSelector}.
 */
@ApplicationScoped
@Typed(HybridEpisodicStore.class)
public class HybridEpisodicStore implements EpisodicStore {

    private final MarkdownEpisodicFiles files;
    private final JournalRepository journals;
    private final PgWriteProbe writeProbe;

    @Inject
    public HybridEpisodicStore(AgentConfig config, JournalRepository journals,
            PgWriteProbe writeProbe) {
        this(config.episodic().root(), journals, writeProbe);
    }

    HybridEpisodicStore(String root, JournalRepository journals, PgWriteProbe writeProbe) {
        this.files = new MarkdownEpisodicFiles(Path.of(root));
        this.journals = journals;
        this.writeProbe = writeProbe;
    }

    @Override
    public boolean existsForDate(LocalDate date) {
        return journals.existsForDate(date);
    }

    @Override
    public void storeEpisode(LocalDate date, String summary, int messageCount) {
        if (journals.existsForDate(date)) {
            Log.debugf("Journal already exists for %s, skipping", date);
            return;
        }
        files.write(date, summary, messageCount);
        journals.store(date, summary, messageCount);
    }

    @Override
    public List<JournalSummary> listJournals() {
        return journals.listJournals();
    }

    @Override
    public boolean deleteForDate(LocalDate date) {
        boolean file = files.delete(date);
        return journals.deleteForDate(date) || file;
    }

    @Override
    public long count() {
        return journals.count();
    }

    @Override
    public long purgeAll() {
        files.deleteAll();
        return journals.deleteAll();
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
        writeProbe.verify(PgWriteProbe.Table.JOURNAL);
    }
}
