package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.markdown.ReplyFeedbackJson;

/** The marks on replies. They name a turn and hold the owner's note, never the reply itself. */
@ApplicationScoped
class FeedbackExport implements ExportPart {

    private final FeedbackStore marks;

    @Inject
    FeedbackExport(FeedbackStore marks) {
        this.marks = marks;
    }

    @Override
    public String name() {
        return "feedback";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        sink.jsonLines("feedback.jsonl", marks.listAll().stream().map(ReplyFeedbackJson::document).toList());
    }
}
