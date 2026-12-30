package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.markdown.ReplyFeedbackJson;
import tools.jackson.databind.JsonNode;

/** One mark for a turn. The one that is here wins, because the owner may have changed it since. */
@ApplicationScoped
class FeedbackImport implements ImportPart {

    private final FeedbackStore marks;

    @Inject
    FeedbackImport(FeedbackStore marks) {
        this.marks = marks;
    }

    @Override
    public String name() {
        return "feedback";
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries) throws IOException {
        List<ImportItem> items = new ArrayList<>();
        for (JsonNode document : entries.jsonLines("feedback.jsonl")) {
            String line = "line " + (items.size() + 1);
            try {
                ReplyFeedback mark = ReplyFeedbackJson.read(document);
                items.add(marks.find(mark.turnId()).isPresent() ? ImportItem.unchanged(line)
                        : ImportItem.add(line, () -> marks.save(mark)));
            } catch (IllegalArgumentException | DateTimeException e) {
                items.add(ImportItem.skip(line, "it is not a mark this release can read"));
            }
        }
        return items;
    }
}
