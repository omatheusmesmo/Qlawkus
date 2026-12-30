package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownEpisodicFiles;

@ApplicationScoped
class JournalsExport implements ExportPart {

    private final EpisodicStore journals;

    @Inject
    JournalsExport(EpisodicStore journals) {
        this.journals = journals;
    }

    @Override
    public String name() {
        return "journals";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        for (JournalSummary journal : journals.listJournals()) {
            sink.text(journal.date() + ".md", MarkdownEpisodicFiles.render(journal.date(), journal.summary(),
                    journal.messageCount(), journal.createdAt()));
        }
    }
}
