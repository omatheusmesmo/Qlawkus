package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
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
    public List<ImportItem> plan(ImportEntries entries) throws IOException {
        List<JournalSummary> known = journals.listJournals();
        List<ImportItem> items = new ArrayList<>();
        for (String file : entries.names()) {
            items.add(item(file, entries.text(file).orElseThrow(), known));
        }
        return items;
    }

    private ImportItem item(String file, String text, List<JournalSummary> known) {
        JournalRecord journal;
        try {
            journal = MarkdownEpisodicFiles.read(file, text);
        } catch (DateTimeException e) {
            return ImportItem.skip(file, "it does not say its date");
        }
        if (journal.summary().isBlank()) {
            return ImportItem.skip(file, "it has no text");
        }
        return known.stream().filter(there -> journal.date().equals(there.date())).findFirst()
                .map(there -> there.summary() != null && there.summary().strip().equals(journal.summary())
                        ? ImportItem.unchanged(file)
                        : ImportItem.skip(file, "there is another journal of that day"))
                .orElseGet(() -> ImportItem.add(file, () -> save(journal)));
    }

    /** The journal last: once it is there, the same import again takes the day for done. */
    private void save(JournalRecord journal) {
        facts.store(journal.summary(), Map.of("source", MemorySource.EPISODIC_CONSOLIDATOR.value(), "date",
                journal.date().toString(), FactOrigin.KEY, FactOrigin.EXTERNAL.value()));
        journals.storeEpisode(journal.date(), journal.summary(), journal.messageCount());
    }
}
