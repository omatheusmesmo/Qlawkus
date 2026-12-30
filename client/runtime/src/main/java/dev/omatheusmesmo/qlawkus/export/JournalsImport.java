package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownEpisodicFiles;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownEpisodicFiles.JournalRecord;

/**
 * One journal for a day. Its copy among the facts, which is what a search finds, is made again and counts as external,
 * because nothing says any more what the conversations of that day had read.
 */
@ApplicationScoped
class JournalsImport implements ImportPart {

    private final EpisodicStore journals;
    private final FactStore facts;

    @Inject
    JournalsImport(EpisodicStore journals, FactStore facts) {
        this.journals = journals;
        this.facts = facts;
    }

    @Override
    public String name() {
        return "journals";
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
        List<JournalSummary> known = journals.listJournals();
        List<ImportItem> items = new ArrayList<>();
        Set<LocalDate> archived = new HashSet<>();
        for (String file : entries.names()) {
            items.add(item(file, entries.text(file).orElseThrow(), known, mode, archived));
        }
        if (mode == ImportMode.REPLACE) {
            known.stream().filter(there -> !archived.contains(there.date()))
                    .forEach(there -> items.add(ImportItem.remove(String.valueOf(there.date()), () -> remove(there))));
        }
        return items;
    }

    private ImportItem item(String file, String text, List<JournalSummary> known, ImportMode mode,
            Set<LocalDate> archived) {
        JournalRecord journal;
        try {
            journal = MarkdownEpisodicFiles.read(file, text);
        } catch (DateTimeException e) {
            return ImportItem.skip(file, "it does not say its date");
        }
        if (journal.summary().isBlank()) {
            return ImportItem.skip(file, "it has no text");
        }
        archived.add(journal.date());
        Optional<JournalSummary> there = known.stream().filter(one -> journal.date().equals(one.date())).findFirst();
        if (there.isEmpty()) {
            return ImportItem.add(file, () -> save(journal));
        }
        String summary = there.get().summary();
        if (summary != null && summary.strip().equals(journal.summary())) {
            return ImportItem.unchanged(file);
        }
        if (mode == ImportMode.ADD) {
            return ImportItem.skip(file, "there is another journal of that day");
        }
        return ImportItem.add(file, () -> {
            remove(there.get());
            save(journal);
        });
    }

    private void remove(JournalSummary there) {
        if (there.summary() != null) {
            facts.delete(FactChunker.factId(there.summary()));
        }
        journals.deleteForDate(there.date());
    }

    /** The journal last: once it is there, the same import again takes the day for done. */
    private void save(JournalRecord journal) {
        facts.store(journal.summary(), Map.of("source", MemorySource.EPISODIC_CONSOLIDATOR.value(), "date",
                journal.date().toString(), FactOrigin.KEY, FactOrigin.EXTERNAL.value()));
        journals.storeEpisode(journal.date(), journal.summary(), journal.messageCount());
    }
}
