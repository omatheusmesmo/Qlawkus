package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.markdown.ReplyFeedbackJson;
import tools.jackson.databind.JsonNode;

/**
 * One mark for a turn. Without a replacement the one that is here wins, because the owner may have changed it since.
 */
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
    public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
        List<ImportItem> items = new ArrayList<>();
        Set<String> archived = new HashSet<>();
        for (JsonNode document : entries.jsonLines("feedback.jsonl")) {
            String line = "line " + (items.size() + 1);
            try {
                ReplyFeedback mark = ReplyFeedbackJson.read(document);
                archived.add(mark.turnId());
                boolean stays = marks.find(mark.turnId())
                        .filter(here -> mode == ImportMode.ADD || isSame(here, mark)).isPresent();
                items.add(stays ? ImportItem.unchanged(line) : ImportItem.add(line, () -> marks.save(mark)));
            } catch (IllegalArgumentException | DateTimeException e) {
                items.add(ImportItem.skip(line, "it is not a mark this release can read"));
            }
        }
        if (mode == ImportMode.REPLACE) {
            marks.listAll().stream().map(ReplyFeedback::turnId).filter(turn -> !archived.contains(turn))
                    .forEach(turn -> items.add(ImportItem.remove(turn, () -> marks.delete(turn))));
        }
        return items;
    }

    private static boolean isSame(ReplyFeedback here, ReplyFeedback archived) {
        return here.rating() == archived.rating() && Objects.equals(here.note(), archived.note());
    }
}
